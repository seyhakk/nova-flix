package com.aifilmflix.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

internal class CatalogRepository(private val context: Context) {
    private val legacyPrefs = context.getSharedPreferences("nova_catalog", Context.MODE_PRIVATE)
    private val cacheFile = File(context.filesDir, "catalog_cache.json")

    @Volatile
    private var memo: CatalogFeed? = null

    // Reads the cached catalog. Call from a background dispatcher: it parses a large JSON file.
    internal fun cached(): CatalogFeed? {
        memo?.let { return it }
        val json = when {
            cacheFile.exists() -> runCatching { cacheFile.readText(Charsets.UTF_8) }.getOrNull()
            else -> legacyPrefs.getString(KEY_CACHE, null)
        } ?: return null
        val parsed = runCatching { parseCatalogFeed(json) }.getOrNull() ?: return null
        memo = parsed
        if (!cacheFile.exists()) {
            // migrate old SharedPreferences cache to file storage
            runCatching { cacheFile.writeText(json, Charsets.UTF_8) }
            legacyPrefs.edit().remove(KEY_CACHE).apply()
        }
        return parsed
    }

    internal suspend fun refresh(): Result<CatalogFeed> = withContext(Dispatchers.IO) {
        runCatching {
            val byId = LinkedHashMap<String, Film>()
            ROUTES.forEachIndexed { index, route ->
                if (index > 0) delay(750)
                val page = fetch(url = "$BASE$route")
                parseCatalogHtml(page).forEach { film -> byId.putIfAbsent(film.bookmarkId, film) }
            }
            if (byId.isEmpty()) error("Scraper found no films on the catalog pages")
            val feed = CatalogFeed(
                films = byId.values.toList(),
                source = BASE,
                generatedAt = Instant.now().toString()
            )
            // write to a temp file first so a failed write never leaves a truncated cache
            val json = feed.toJson()
            val tmp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
            legacyPrefs.edit().remove(KEY_CACHE).apply()
            memo = feed
            feed
        }
    }

    private fun fetch(url: String): String {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("Accept", "text/html")
                    setRequestProperty("User-Agent", "NovaFlix/0.3 (authorized catalog integration)")
                }
                try {
                    if (connection.responseCode !in 200..299) {
                        error("Catalog page returned ${connection.responseCode}")
                    }
                    return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                last = error
                if (attempt < 2) Thread.sleep(750L * (attempt + 1))
            }
        }
        throw error("Could not fetch $url: ${last?.message ?: "unknown error"}")
    }

    private companion object {
        const val KEY_CACHE = "latest_feed"
        const val BASE = "https://aifilmflix.com"
        val ROUTES = listOf("/features", "/new", "/shorts", "/series")
    }
}
