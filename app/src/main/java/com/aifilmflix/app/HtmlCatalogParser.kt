package com.aifilmflix.app

private val cardRegex = Regex("""<a\b[^>]*\bclass=["'][^"']*\bcard\b[^"']*["'][^>]*>[\s\S]*?</a>""", RegexOption.IGNORE_CASE)

internal fun parseCatalogHtml(page: String): List<Film> {
    val films = mutableListOf<Film>()
    for (match in cardRegex.findAll(page)) {
        val block = match.value
        val openTag = block.substringBefore('>') + ">"
        val href = attribute(openTag, "href") ?: continue
        if (!href.startsWith("/watch/")) continue
        val platform = attribute(openTag, "data-platform")?.lowercase().orEmpty()
        val embed = attribute(openTag, "data-embed").orEmpty()
        val videoId = when (platform) {
            "youtube" -> Regex("""(?:embed/|watch\?v=|youtu\.be/)([A-Za-z0-9_-]{11})""").find(embed)?.groupValues?.getOrNull(1)
            "vimeo" -> Regex("""vimeo\.com/(?:video/)?(\d+)""").find(embed)?.groupValues?.getOrNull(1)
            else -> null
        } ?: continue
        val title = decodeHtml(attribute(openTag, "data-title").orEmpty()).trim()
            .ifBlank { stripTags(Regex("""<h3[^>]*class=["'][^"']*card-title[^"']*["'][^>]*>([\s\S]*?)</h3>""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty()).trim() }
        if (title.isBlank()) continue
        val meta = decodeHtml(stripTags(Regex("""<p[^>]*class=["'][^"']*card-meta[^"']*["'][^>]*>([\s\S]*?)</p>""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1).orEmpty())).trim()
        val creator = decodeHtml(attribute(openTag, "data-creator").orEmpty()).trim()
            .ifBlank { meta.substringBefore(" · ").trim() }
            .ifBlank { "Unknown creator" }
        val genres = decodeHtml(attribute(openTag, "data-genres").orEmpty())
            .split(",").map { it.trim().replaceFirstChar { c -> c.uppercase() } }.filter { it.isNotBlank() }.distinct()
        val thumbnail = decodeHtml(
            Regex("""<img\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.getOrNull(1).orEmpty()
        ).takeIf { it.isNotBlank() }
        val description = decodeHtml(stripTags(
            Regex("""<p[^>]*class=["'][^"']*card-log[^"']*["'][^>]*>([\s\S]*?)</p>""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.getOrNull(1).orEmpty()
        )).trim().takeIf { it.isNotBlank() }
        val scoreText = Regex("""<span[^>]*class=["'][^"']*\bscore\b[^"']*["'][^>]*>([^<]*)</span>""", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.getOrNull(1)?.trim()
        val viewsText = Regex("""<span[^>]*class=["'][^"']*\bcard-views\b[^"']*["'][^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.getOrNull(1)?.let(::stripTags)?.trim().orEmpty()
        val provider = if (platform == "vimeo") VideoProvider.VIMEO else VideoProvider.YOUTUBE
        val sourceUrl = if (provider == VideoProvider.YOUTUBE) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            "https://vimeo.com/$videoId"
        }
        val slug = attribute(openTag, "data-slug")?.takeIf { it.isNotBlank() } ?: href.trimStart('/')
        val cover = thumbnail ?: if (provider == VideoProvider.YOUTUBE) {
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        } else null
        films += Film(
            videoId = videoId,
            title = title,
            channel = creator,
            genres = genres,
            provider = provider,
            thumbnailUrl = cover,
            canonicalUrl = "https://aifilmflix.com$href",
            description = description,
            score = scoreText?.toDoubleOrNull(),
            views = parseViews(viewsText)
        )
    }
    return films.distinctBy { it.bookmarkId }
}

private fun attribute(tag: String, name: String): String? =
    Regex("""\b${Regex.escape(name)}=["']([^"']*)["']""").find(tag)?.groupValues?.getOrNull(1)

private fun stripTags(raw: String): String = raw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ")

private fun decodeHtml(value: String): String {
    if (value.indexOf('&') < 0) return value
    return Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""").replace(value) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            else -> {
                val code = if (entity.startsWith("#x")) entity.drop(2).toIntOrNull(16) else entity.drop(1).toIntOrNull()
                code?.let { String(Character.toChars(it)) } ?: match.value
            }
        }
    }
}

private fun parseViews(raw: String): Long? {
    val match = Regex("""([\d.]+)\s*([KMB])?""").find(raw.replace(",", "")) ?: return null
    val amount = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2].uppercase()) {
        "K" -> 1_000.0
        "M" -> 1_000_000.0
        "B" -> 1_000_000_000.0
        else -> 1.0
    }
    return (amount * multiplier).toLong()
}
