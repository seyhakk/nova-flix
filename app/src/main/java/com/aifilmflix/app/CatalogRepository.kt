package com.aifilmflix.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

internal class CatalogRepository(private val context: Context) {
    private val metaPrefs = context.getSharedPreferences("nova_feed_meta", Context.MODE_PRIVATE)
    private val legacyPrefs = context.getSharedPreferences("nova_catalog", Context.MODE_PRIVATE)
    private val cacheFile = File(context.filesDir, "catalog_cache.json")

    @Volatile
    private var memo: CatalogFeed? = null

    // Reads the cached catalog. Call from a background dispatcher: it parses a large JSON file.
    internal fun cached(): CatalogFeed? {
        memo?.let { return it }
        val json = when {
            cacheFile.exists() -> runCatching { cacheFile.readText(Charsets.UTF_8) }.getOrNull()
            else -> legacyPrefs.getString(KEY_LEGACY_CACHE, null)
        } ?: return null
        val parsed = runCatching { parseCatalogFeed(json) }.getOrNull() ?: return null
        memo = parsed
        if (!cacheFile.exists()) {
            runCatching { cacheFile.writeText(json, Charsets.UTF_8) }
            legacyPrefs.edit().remove(KEY_LEGACY_CACHE).apply()
        }
        return parsed
    }

    // True when there is no cache or the last successful fetch is older than the TTL.
    internal fun isStale(): Boolean {
        if (memo == null && !cacheFile.exists() && legacyPrefs.getString(KEY_LEGACY_CACHE, null) == null) {
            return true
        }
        val fetchedAt = metaPrefs.getLong(KEY_FETCHED_AT, 0L)
        return fetchedAt == 0L || System.currentTimeMillis() - fetchedAt > FETCH_TTL_MS
    }

    internal suspend fun refresh(): Result<CatalogFeed> = withContext(Dispatchers.IO) {
        runCatching {
            val result = download()
            when (result) {
                is Download.Unchanged -> {
                    metaPrefs.edit().putLong(KEY_FETCHED_AT, System.currentTimeMillis()).apply()
                    cached() ?: error("Feed is unchanged but no local catalog is cached")
                }
                is Download.Fresh -> {
                    val feed = parseCatalogFeed(result.json)
                    if (feed.films.isEmpty()) error("Catalog feed contained no films")
                    writeCache(result.json)
                    metaPrefs.edit()
                        .putLong(KEY_FETCHED_AT, System.currentTimeMillis())
                        .apply {
                            if (result.etag != null) putString(KEY_ETAG, result.etag) else remove(KEY_ETAG)
                            if (result.lastModified != null) putString(KEY_LAST_MODIFIED, result.lastModified)
                            else remove(KEY_LAST_MODIFIED)
                        }
                        .apply()
                    memo = feed
                    feed
                }
            }
        }
    }

    private fun download(): Download {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val connection = (URL(FEED_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "NovaFlix/0.3 (authorized catalog integration)")
                    metaPrefs.getString(KEY_ETAG, null)?.let { setRequestProperty("If-None-Match", it) }
                    metaPrefs.getString(KEY_LAST_MODIFIED, null)?.let { setRequestProperty("If-Modified-Since", it) }
                }
                try {
                    return when (connection.responseCode) {
                        304 -> Download.Unchanged
                        in 200..299 -> Download.Fresh(
                            json = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() },
                            etag = connection.getHeaderField("ETag"),
                            lastModified = connection.getHeaderField("Last-Modified")
                        )
                        else -> error("Catalog feed returned ${connection.responseCode}")
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                last = error
                if (attempt < 2) Thread.sleep(1_000L * (attempt + 1))
            }
        }
        throw error("Could not fetch catalog feed: ${last?.message ?: "unknown error"}")
    }

    private fun writeCache(json: String) {
        val tmp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(cacheFile)) {
            cacheFile.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
        legacyPrefs.edit().remove(KEY_LEGACY_CACHE).apply()
    }

    private sealed interface Download {
        data class Fresh(val json: String, val etag: String?, val lastModified: String?) : Download
        data object Unchanged : Download
    }

    private companion object {
        const val FEED_URL = "https://seyhakk.github.io/nova-flix/catalog.json"
        const val KEY_LEGACY_CACHE = "latest_feed"
        const val KEY_ETAG = "etag"
        const val KEY_LAST_MODIFIED = "last_modified"
        const val KEY_FETCHED_AT = "fetched_at"
        const val FETCH_TTL_MS = 24L * 60 * 60 * 1000
    }
}
