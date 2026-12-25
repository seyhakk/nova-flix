package com.aifilmflix.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.random.Random

internal enum class VideoProvider(val label: String) {
    YOUTUBE("YouTube"),
    VIMEO("Vimeo"),
    CLIFF("CLIFF"),
    JY987("JY987")
}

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
    val highResThumbnailUrl: String?
        get() = if (provider == VideoProvider.YOUTUBE) {
            when {
                thumbnailUrl == null -> "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
                "hqdefault" in thumbnailUrl -> thumbnailUrl.replace("hqdefault", "maxresdefault")
                "sddefault" in thumbnailUrl -> thumbnailUrl.replace("sddefault", "maxresdefault")
                else -> thumbnailUrl
            }
        } else thumbnailUrl
    val genre = genres.joinToString(" · ")
    val sourceUrl = sourceUrlOverride ?: when (provider) {
        VideoProvider.YOUTUBE -> "https://www.youtube.com/watch?v=$videoId"
        VideoProvider.VIMEO -> "https://vimeo.com/$videoId"
        VideoProvider.CLIFF -> "https://watchcliff.com/en/watch/$videoId"
        VideoProvider.JY987 -> canonicalUrl ?: "https://jy987.com/"
    }
    val embedUrl = when (provider) {
        VideoProvider.YOUTUBE -> embedUrlOverride
            ?: "https://www.youtube.com/embed/$videoId?playsinline=1&rel=0"
        VideoProvider.VIMEO -> cleanVimeoEmbedUrl(
            embedUrlOverride ?: "https://player.vimeo.com/video/$videoId?playsinline=1"
        )
        VideoProvider.CLIFF -> embedUrlOverride
            ?: "https://watchcliff.com/en/watch/$videoId"
        VideoProvider.JY987 -> embedUrlOverride
            ?: "https://jy987.com/"
    }
}

private val vimeoReplacedParams = setOf(
    "playsinline", "title", "byline", "portrait", "badge", "vimeo_logo", "logo", "dnt", "pip", "controls"
)
private val vimeoCleanParams = listOf(
    "playsinline=1", "title=0", "byline=0", "portrait=0",
    "badge=0", "vimeo_logo=0", "dnt=1", "pip=0", "controls=1"
)

internal fun cleanVimeoEmbedUrl(url: String): String {
    val base = url.substringBefore('?')
    val kept = url.substringAfter('?', "").split('&').filter { param ->
        param.isNotBlank() && param.substringBefore('=') !in vimeoReplacedParams
    }
    return base + "?" + (kept + vimeoCleanParams).joinToString("&")
}

internal data class CatalogFeed(
    val films: List<Film>,
    val source: String,
    val generatedAt: String?
) {
    val featured: Film? get() = films.firstOrNull()
    val genres: List<String> by lazy {
        films.flatMap { it.genres }.mapNotNull(::normalizeGenre).distinct().sorted()
    }
    internal val topRatedPicks: List<Film> by lazy { topRated(this, 20) }
    internal val slideshowPicksCached: List<Film> by lazy { slideshowPicks(this) }
    internal val recommendPicksCached: List<Film> by lazy {
        collapseSeriesEpisodes(films.shuffled()).take(200)
    }
    internal val filmsById: Map<String, Film> by lazy { films.associateBy { it.bookmarkId } }
    internal val episodesBySeries: Map<String, List<Film>> by lazy {
        films.filter { it.provider in EPISODE_PROVIDERS }
            .groupBy(::seriesCountKey)
            .mapValues { (_, episodes) ->
                episodes.sortedWith(
                    compareBy<Film> { it.episodeNumber ?: Int.MAX_VALUE }.thenBy { it.title }
                )
            }
    }
    internal val episodeCounts: Map<String, Int> by lazy {
        episodesBySeries.mapValues { (_, episodes) -> episodes.size }
    }
    val discoverable: List<Film> get() = films

    internal fun warm() {
        genres
        topRatedPicks
        slideshowPicksCached
        recommendPicksCached
        filmsById
        episodesBySeries
        episodeCounts
    }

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
                "cliff" -> VideoProvider.CLIFF
                "jy987" -> VideoProvider.JY987
                else -> VideoProvider.YOUTUBE
            }
            val genres = buildList {
                val values = item.optJSONArray("genres")
                if (values != null) {
                    for (i in 0 until values.length()) add(values.optString(i))
                } else {
                    item.optString("genres").split(",").forEach { add(it.trim()) }
                }
            }.filter { it.isNotBlank() }.mapNotNull(::normalizeGenre).distinct()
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
    val feed = CatalogFeed(films, root.optString("source"), root.optString("generatedAt").takeIf { it.isNotBlank() })
    feed.warm()
    return feed
}

internal val seedCatalog = CatalogFeed(
    films = listOf(
        Film("nwfqf2VP7Eo", "NOMADS", "D4 - Studios", listOf("Sci-Fi")),
        Film("cO4s9ebGDOo", "The Last Sun-Eater: A Story of Betrayal and the Dying Light", "MP Entertainment", listOf("Sci-Fi")),
        Film("FskY7GVzwkQ", "AFTERFALL", "FaintLight Films", listOf("Sci-Fi")),
        Film("3wAKPwTqoIA", "The Phone", "The Dread Tapes", listOf("Horror")),
        Film("P0IBbSaTj68", "The Merman Who Loved A Human", "Cinema Fictions", listOf("Fantasy")),
        Film("Y86JZtNnZPM", "ICE PLANET", "AiO Films", listOf("Sci-Fi")),
        Film("agSrdYQwp2g", "THE OPERATOR", "EpicFrame Studios", listOf("Sci-Fi")),
        Film("6N1-LUBrWIY", "The Last Viking: Army of the Dead", "Epic AI Films", listOf("Horror")),
        Film("gLy44nVSleo", "The Sentient", "Ad Astra Production", listOf("Sci-Fi"))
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

private val genreAliases = mapOf(
    "脑洞悬疑" to "Sci-Fi Mystery",
    "反转" to "Twist",
    "年代穿越" to "Period Time-Travel",
    "女频恋爱" to "Romance",
    "古装仙侠" to "Costume Fantasy",
    "剧情" to "Drama",
    "其他" to "Other",
    "现代都市" to "Modern Urban",
    "ai漫剧" to "AI Anime",
    "爱情" to "Romance",
    "sci-fi mystery" to "Sci-Fi Mystery",
    "twist" to "Twist",
    "period time-travel" to "Period Time-Travel",
    "romance" to "Romance",
    "costume fantasy" to "Costume Fantasy",
    "science fiction" to "Sci-Fi",
    "sci-fi" to "Sci-Fi",
    "sci fi" to "Sci-Fi",
    "drama" to "Drama",
    "other" to "Other",
    "modern urban" to "Modern Urban",
    "ai anime" to "AI Anime",
    "true-crime" to "Crime",
    "true crime" to "Crime",
    "crime" to "Crime",
    "historical" to "History",
    "history" to "History",
    "bl" to "BL",
    "mystery" to "Mystery",
    "comedy" to "Comedy",
    "horror" to "Horror",
    "fantasy" to "Fantasy",
    "action" to "Action",
    "thriller" to "Thriller",
    "pets" to "Pets",
    "western" to "Western",
    "family" to "Family"
)

internal fun normalizeGenre(raw: String): String? {
    val cleaned = raw.trim().replace(Regex("\\s+"), " ").trimEnd('.')
    if (cleaned.isBlank()) return null
    genreAliases[cleaned.lowercase()]?.let { return it }
    if (cleaned.any { it in '一'..'鿿' }) return "Other"
    return cleaned.split(' ').joinToString(" ") { word ->
        word.split('-').joinToString("-") { part ->
            if (part.isEmpty()) part else part.replaceFirstChar { it.uppercase() }
        }
    }
}

internal fun discover(catalog: CatalogFeed, query: String, genre: String?): List<Film> {
    val term = query.trim()
    return catalog.films.filter { film ->
        val cleanGenres = film.genres.mapNotNull(::normalizeGenre)
        (genre == null || normalizeGenre(genre) in cleanGenres) &&
            (term.isBlank() || film.title.contains(term, true) ||
                film.channel.contains(term, true) ||
                cleanGenres.any { it.contains(term, true) })
    }
}

internal enum class DiscoverType(val label: String) {
    ALL("All"),
    MOVIES("Movies"),
    SERIES("Series")
}

internal enum class DiscoverSort(val label: String) {
    RANDOM("Shuffled"),
    TOP_RATED("Top rated"),
    MOST_VIEWED("Most viewed")
}

internal data class DiscoverFilters(
    val provider: VideoProvider? = null,
    val khmerOnly: Boolean = false,
    val type: DiscoverType = DiscoverType.ALL,
    val minScore: Double = 0.0,
    val sort: DiscoverSort = DiscoverSort.RANDOM
) {
    val activeCount: Int
        get() = listOf(
            provider != null,
            khmerOnly,
            type != DiscoverType.ALL,
            minScore > 0.0,
            sort != DiscoverSort.RANDOM
        ).count { it }

    fun summary(): String? = buildList {
        provider?.let { add(it.label) }
        if (khmerOnly) add("Khmer dub")
        if (type != DiscoverType.ALL) add(type.label)
        if (minScore > 0.0) add("${minScore.toInt()}★+")
        if (sort != DiscoverSort.RANDOM) add(sort.label)
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun filterDiscover(films: List<Film>, filters: DiscoverFilters): List<Film> {
    if (filters.provider == null && !filters.khmerOnly &&
        filters.type == DiscoverType.ALL && filters.minScore <= 0.0
    ) return films
    return films.filter { film ->
        (filters.provider == null || film.provider == filters.provider) &&
            (!filters.khmerOnly || film.hasPlayableKhmer) &&
            when (filters.type) {
                DiscoverType.ALL -> true
                DiscoverType.MOVIES -> film.provider !in EPISODE_PROVIDERS
                DiscoverType.SERIES -> film.provider in EPISODE_PROVIDERS
            } &&
            (filters.minScore <= 0.0 || (film.score ?: 0.0) >= filters.minScore)
    }
}

private fun orderDiscover(films: List<Film>, filters: DiscoverFilters, shuffleSeed: Long): List<Film> =
    when (filters.sort) {
        DiscoverSort.TOP_RATED -> films.sortedWith(
            compareByDescending<Film> { it.score ?: 0.0 }
                .thenByDescending { it.views ?: 0L }
                .thenBy { it.title }
        )
        DiscoverSort.MOST_VIEWED -> films.sortedWith(
            compareByDescending<Film> { it.views ?: 0L }
                .thenByDescending { it.score ?: 0.0 }
                .thenBy { it.title }
        )
        DiscoverSort.RANDOM -> if (shuffleSeed == 0L) films else films.shuffled(Random(shuffleSeed))
    }

// Builds collapsed Discover results for every genre in one pass over matching films.
// A non-zero shuffleSeed randomizes each page while staying stable until the next refresh.
internal fun discoverByGenre(
    catalog: CatalogFeed,
    query: String,
    shuffleSeed: Long = 0L,
    filters: DiscoverFilters = DiscoverFilters()
): Map<String?, List<Film>> {
    val base = filterDiscover(discover(catalog, query, null), filters)
    val matched = orderDiscover(base, filters, shuffleSeed)
    val buckets = linkedMapOf<String, MutableList<Film>>()
    for (film in matched) {
        film.genres.mapNotNull(::normalizeGenre).distinct().forEach { genre ->
            buckets.getOrPut(genre) { mutableListOf() }.add(film)
        }
    }
    val results = linkedMapOf<String?, List<Film>>()
    results[null] = collapseSeriesEpisodes(matched)
    for (genre in catalog.genres) {
        results[genre] = collapseSeriesEpisodes(buckets[genre].orEmpty())
    }
    return results
}

internal fun seriesCountKey(film: Film): String = "${film.provider}:${film.seriesKey}"

internal fun seriesEpisodeCounts(catalog: CatalogFeed): Map<String, Int> =
    catalog.films
        .filter { it.provider in EPISODE_PROVIDERS }
        .groupingBy(::seriesCountKey)
        .eachCount()

private val CLIFF_EPISODE_MARKER = Regex("\\s+[—–-]\\s+EP\\.?\\s*\\d+", RegexOption.IGNORE_CASE)
private val EPISODE_NUMBER = Regex("\\bEP\\.?\\s*(\\d+)", RegexOption.IGNORE_CASE)
private val EPISODE_PROVIDERS = setOf(VideoProvider.CLIFF, VideoProvider.JY987)

internal val Film.seriesTitle: String
    get() {
        if (provider !in EPISODE_PROVIDERS) return title
        val match = CLIFF_EPISODE_MARKER.find(title) ?: return title
        return title.substring(0, match.range.first).trim().ifBlank { title }
    }

internal val Film.seriesKey: String
    get() = if (provider in EPISODE_PROVIDERS) {
        canonicalUrl?.substringBefore('?')?.trimEnd('/')?.takeIf { it.isNotBlank() }
            ?: "${provider.name.lowercase()}:${seriesTitle.lowercase()}"
    } else bookmarkId

internal val Film.episodeNumber: Int?
    get() = if (provider in EPISODE_PROVIDERS) {
        EPISODE_NUMBER.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
    } else null

internal val Film.episodeLabel: String?
    get() = episodeNumber?.let { "EP.%02d".format(it) }

internal val Film.episodeDisplayTitle: String
    get() {
        if (provider !in EPISODE_PROVIDERS) return title
        val series = seriesTitle
        if (!title.startsWith(series)) return title
        return title.removePrefix(series).trimStart(' ', '—', '–', '-').trim().ifBlank { title }
    }

internal fun cliffEpisodes(catalog: CatalogFeed, film: Film): List<Film> {
    if (film.provider !in EPISODE_PROVIDERS) return listOf(film)
    return catalog.episodesBySeries[seriesCountKey(film)] ?: listOf(film)
}

internal fun nextEpisode(catalog: CatalogFeed, film: Film): Film? {
    if (film.provider !in EPISODE_PROVIDERS) return null
    val episodes = cliffEpisodes(catalog, film)
    val index = episodes.indexOfFirst { it.bookmarkId == film.bookmarkId }
    if (index < 0) return null
    return episodes.getOrNull(index + 1)
}

internal fun seriesResumeEpisode(
    episodes: List<Film>,
    history: Map<String, WatchHistoryEntry>
): Film? = episodes
    .mapNotNull { episode -> history[episode.bookmarkId]?.let { episode to it } }
    .filter { (_, entry) -> !entry.completed && entry.timeMs > 0L }
    .maxByOrNull { it.second.updatedAt }
    ?.first

internal fun collapseSeriesEpisodes(films: List<Film>): List<Film> {
    val buckets = linkedMapOf<String, MutableList<Film>>()
    for (film in films) {
        val key = if (film.provider in EPISODE_PROVIDERS) {
            "series:${film.provider}:${film.seriesKey}"
        } else {
            "film:${film.bookmarkId}"
        }
        buckets.getOrPut(key) { mutableListOf() }.add(film)
    }
    return buckets.values.map { episodes ->
        val first = episodes.first()
        if (first.provider in EPISODE_PROVIDERS) {
            episodes.minWith(
                compareBy<Film> { it.episodeNumber ?: Int.MAX_VALUE }.thenBy { it.title }
            )
        } else {
            first
        }
    }
}

internal fun seriesEpisodeCount(catalog: CatalogFeed, film: Film): Int {
    if (film.provider !in EPISODE_PROVIDERS) return 1
    return catalog.episodeCounts[seriesCountKey(film)] ?: 1
}

private fun seriesPicks(catalog: CatalogFeed, provider: VideoProvider, limit: Int): List<Film> {
    return catalog.films
        .filter { it.provider == provider }
        .groupBy { it.seriesKey }
        .values
        .mapNotNull { episodes ->
            episodes.sortedWith(compareBy<Film> { it.episodeNumber ?: Int.MAX_VALUE }.thenBy { it.title }).firstOrNull()
        }
        .sortedWith(compareByDescending<Film> { it.score ?: 0.0 }.thenByDescending { it.views ?: 0L }.thenBy { it.seriesTitle })
        .take(limit)
}

internal fun cliffSeriesPicks(catalog: CatalogFeed, limit: Int = 20): List<Film> =
    seriesPicks(catalog, VideoProvider.CLIFF, limit)

internal fun jy987SeriesPicks(catalog: CatalogFeed, limit: Int = 20): List<Film> =
    seriesPicks(catalog, VideoProvider.JY987, limit)

internal fun providerPicks(catalog: CatalogFeed, provider: VideoProvider, limit: Int = 20): List<Film> {
    if (provider in EPISODE_PROVIDERS) return seriesPicks(catalog, provider, limit)
    return catalog.films
        .filter { it.provider == provider }
        .sortedWith(
            compareByDescending<Film> { it.score ?: 0.0 }
                .thenByDescending { it.views ?: 0L }
                .thenBy { it.title }
        )
        .take(limit)
}

internal fun slideshowPicks(catalog: CatalogFeed, limit: Int = 8): List<Film> {
    val pool = (
        topRated(catalog, 40) + mostViewed(catalog, 40) +
            cliffSeriesPicks(catalog, 10) + jy987SeriesPicks(catalog, 10)
        ).distinctBy { it.bookmarkId }
    val base = if (pool.size >= limit) pool else catalog.films.ifEmpty { seedCatalog.films }
    return base.shuffled().take(limit)
}

// Builds a local, account-free recommendation pool from saved titles and recent watch history.
// Returns empty when there is no profile signal yet so Home can fall back to its random slideshow.
internal fun personalizedPicks(
    catalog: CatalogFeed,
    history: Map<String, WatchHistoryEntry>,
    saved: Set<String>,
    limit: Int = 8,
    seed: Long = 0L
): List<Film> {
    if (limit <= 0) return emptyList()
    val byId = catalog.filmsById + seedCatalog.filmsById
    val genreWeights = mutableMapOf<String, Double>()
    fun addGenres(film: Film, weight: Double) {
        film.genres.mapNotNull(::normalizeGenre).distinct().forEach { genre ->
            genreWeights[genre] = (genreWeights[genre] ?: 0.0) + weight
        }
    }
    history.entries.sortedByDescending { it.value.updatedAt }.take(24).forEachIndexed { index, (id, entry) ->
        val film = byId[id] ?: return@forEachIndexed
        val recency = 1.0 / (1.0 + index * 0.25)
        val signal = if (entry.completed) 1.15 else 1.5
        addGenres(film, signal * recency)
    }
    saved.forEach { id -> byId[id]?.let { addGenres(it, 1.75) } }
    if (genreWeights.isEmpty()) return emptyList()

    val consumed = history.keys + saved
    val ranked = catalog.films.asSequence()
        .filter { it.bookmarkId !in consumed }
        .mapNotNull { film ->
            val affinity = film.genres.mapNotNull(::normalizeGenre).distinct()
                .sumOf { genreWeights[it] ?: 0.0 }
            if (affinity <= 0.0) return@mapNotNull null
            val quality = ((film.score ?: 0.0) / 10.0) * 3.0 +
                ((film.views ?: 0L).coerceAtMost(5_000_000L).toDouble() / 5_000_000.0) * 1.5
            film to (affinity * 5.0 + quality)
        }
        .sortedWith(
            compareByDescending<Pair<Film, Double>> { it.second }
                .thenByDescending { it.first.score ?: 0.0 }
                .thenByDescending { it.first.views ?: 0L }
                .thenBy { it.first.title }
        )
        .map { it.first }
        .take((limit * 30).coerceAtLeast(200))
        .toList()
    val collapsed = collapseSeriesEpisodes(ranked)
    val pool = collapsed.take((limit * 5).coerceAtLeast(limit))
    val picked = if (seed == 0L) pool.take(limit) else pool.shuffled(Random(seed)).take(limit)
    if (picked.size >= limit) return picked
    val pickedIds = picked.mapTo(mutableSetOf()) { it.bookmarkId }
    val fallback = slideshowPicks(catalog, limit * 3)
        .filter { it.bookmarkId !in pickedIds && it.bookmarkId !in consumed }
    return (picked + fallback).take(limit)
}

internal val Film.hasPlayableKhmer: Boolean
    get() = khmer != null && provider != VideoProvider.CLIFF

internal fun filmsWithKhmer(catalog: CatalogFeed, limit: Int = 20): List<Film> =
    catalog.films.filter { it.khmer != null }.take(limit)

internal fun topRated(catalog: CatalogFeed, limit: Int = 20): List<Film> = collapseSeriesEpisodes(catalog.films
    .filter { (it.score ?: 0.0) > 0.0 }
    .sortedWith(
        compareByDescending<Film> { it.score ?: 0.0 }
            .thenByDescending { it.views ?: 0L }
            .thenBy { it.title }
    ))
    .take(limit)

internal fun mostViewed(catalog: CatalogFeed, limit: Int = 20): List<Film> = collapseSeriesEpisodes(catalog.films
    .filter { (it.views ?: 0L) > 0L }
    .sortedWith(
        compareByDescending<Film> { it.views ?: 0L }
            .thenByDescending { it.score ?: 0.0 }
            .thenBy { it.title }
    ))
    .take(limit)

internal fun similarFilms(catalog: CatalogFeed, film: Film, limit: Int = 12): List<Film> {
    val genres = film.genres.map { it.lowercase() }.toSet()
    if (genres.isEmpty()) return emptyList()
    return catalog.films
        .asSequence()
        .filter { it.bookmarkId != film.bookmarkId }
        .filter { it.provider !in EPISODE_PROVIDERS || it.seriesKey != film.seriesKey }
        .map { candidate ->
            val shared = candidate.genres.count { it.lowercase() in genres }
            candidate to shared
        }
        .filter { (_, shared) -> shared > 0 }
        .sortedWith(
            compareByDescending<Pair<Film, Int>> { it.second }
                .thenByDescending { it.first.score ?: 0.0 }
                .thenByDescending { it.first.views ?: 0L }
                .thenBy { it.first.title }
        )
        .map { it.first }
        .take(limit)
        .toList()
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

