package com.aifilmflix.app

import org.json.JSONObject
import java.util.Locale

internal data class PlaybackProgress(
    val timeMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val fraction: Float
        get() = if (durationMs <= 0L) 0f else (timeMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f)
}

private const val MIN_POSITION_MS = 3_000L
private const val MIN_REMAINING_MS = 10_000L

private fun isPlaybackComplete(timeMs: Long, durationMs: Long): Boolean =
    timeMs >= durationMs * 95L / 100L || durationMs - timeMs < MIN_REMAINING_MS

internal data class WatchHistoryEntry(
    val timeMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val completed: Boolean
) {
    val fraction: Float
        get() = if (durationMs <= 0L) 0f else (timeMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f)
}

internal fun recordPlaybackProgress(
    progress: Map<String, PlaybackProgress>,
    bookmarkId: String,
    timeMs: Long,
    durationMs: Long,
    now: Long = System.currentTimeMillis()
): Map<String, PlaybackProgress> {
    if (durationMs <= 0L || timeMs < MIN_POSITION_MS) return progress
    if (isPlaybackComplete(timeMs, durationMs)) return progress - bookmarkId
    return progress + (bookmarkId to PlaybackProgress(timeMs, durationMs, now))
}

internal fun recordWatchHistory(
    history: Map<String, WatchHistoryEntry>,
    bookmarkId: String,
    timeMs: Long,
    durationMs: Long,
    now: Long = System.currentTimeMillis()
): Map<String, WatchHistoryEntry> {
    if (durationMs <= 0L || timeMs < MIN_POSITION_MS) return history
    return history + (bookmarkId to WatchHistoryEntry(
        timeMs = timeMs,
        durationMs = durationMs,
        updatedAt = now,
        completed = isPlaybackComplete(timeMs, durationMs)
    ))
}

internal fun markWatchHistoryStarted(
    history: Map<String, WatchHistoryEntry>,
    bookmarkId: String,
    now: Long = System.currentTimeMillis()
): Map<String, WatchHistoryEntry> {
    val existing = history[bookmarkId]
    return history + (bookmarkId to (existing?.copy(updatedAt = now) ?: WatchHistoryEntry(
        timeMs = 0L,
        durationMs = 0L,
        updatedAt = now,
        completed = false
    )))
}

internal fun encodeWatchHistory(history: Map<String, WatchHistoryEntry>): String {
    val root = JSONObject()
    history.forEach { (id, value) ->
        root.put(id, JSONObject().apply {
            put("timeMs", value.timeMs)
            put("durationMs", value.durationMs)
            put("updatedAt", value.updatedAt)
            put("completed", value.completed)
        })
    }
    return root.toString()
}

internal fun decodeWatchHistory(raw: String?): Map<String, WatchHistoryEntry> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val root = JSONObject(raw)
        buildMap {
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = root.optJSONObject(id) ?: continue
                val timeMs = item.optLong("timeMs", 0L)
                val durationMs = item.optLong("durationMs", 0L)
                val updatedAt = item.optLong("updatedAt", 0L)
                if (durationMs >= 0L) {
                    put(id, WatchHistoryEntry(
                        timeMs = timeMs.coerceIn(0L, durationMs),
                        durationMs = durationMs,
                        updatedAt = updatedAt,
                        completed = item.optBoolean("completed", false)
                    ))
                }
            }
        }
    }.getOrDefault(emptyMap())
}

internal fun watchHistory(
    catalog: CatalogFeed,
    history: Map<String, WatchHistoryEntry>,
    limit: Int = 100
): List<Pair<Film, WatchHistoryEntry>> = history.entries
    .sortedByDescending { it.value.updatedAt }
    .asSequence()
    .mapNotNull { (bookmarkId, entry) -> catalog.filmsById[bookmarkId]?.let { it to entry } }
    .take(limit)
    .toList()

internal fun continueWatching(
    catalog: CatalogFeed,
    progress: Map<String, PlaybackProgress>,
    limit: Int = 12
): List<Film> = progress.entries
    .sortedByDescending { it.value.updatedAt }
    .asSequence()
    .mapNotNull { (bookmarkId, _) -> catalog.filmsById[bookmarkId] }
    .take(limit)
    .toList()

internal fun encodePlaybackProgress(progress: Map<String, PlaybackProgress>): String {
    val root = JSONObject()
    progress.forEach { (id, value) ->
        root.put(id, JSONObject().apply {
            put("timeMs", value.timeMs)
            put("durationMs", value.durationMs)
            put("updatedAt", value.updatedAt)
        })
    }
    return root.toString()
}

internal fun decodePlaybackProgress(raw: String?): Map<String, PlaybackProgress> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val root = JSONObject(raw)
        buildMap {
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = root.optJSONObject(id) ?: continue
                val timeMs = item.optLong("timeMs", 0L)
                val durationMs = item.optLong("durationMs", 0L)
                val updatedAt = item.optLong("updatedAt", 0L)
                if (timeMs > 0L && durationMs > timeMs) {
                    put(id, PlaybackProgress(timeMs, durationMs, updatedAt))
                }
            }
        }
    }.getOrDefault(emptyMap())
}

internal fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}

internal fun formatWatchTime(ms: Long): String {
    val totalMinutes = (ms / 60_000L).coerceAtLeast(0L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h"
        else -> "${minutes}m"
    }
}

internal fun formatCount(value: Long): String = when {
    value >= 1_000_000_000L -> String.format(Locale.US, "%.1fB", value / 1_000_000_000.0)
    value >= 1_000_000L -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
    else -> value.toString()
}
