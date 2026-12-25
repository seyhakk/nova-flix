package com.aifilmflix.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val CLIFF_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

internal fun parseCliffPlaybackUrl(responseJson: String): String? {
    val response = runCatching { JSONObject(responseJson) }.getOrNull() ?: return null
    val source = response.optJSONObject("data")?.optJSONObject("source") ?: return null
    if (!source.optString("kind").equals("MUX", ignoreCase = true)) return null
    return source.optString("url").takeIf { it.startsWith("https://") }
}

private fun fetchCliffPlayback(episodeId: String): String {
    val encodedId = URLEncoder.encode(episodeId, "UTF-8")
    val endpoint = "https://watchcliff.com/api/episodes/$encodedId/playback?locale=en"
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    connection.requestMethod = "POST"
    connection.doOutput = true
    connection.connectTimeout = 15_000
    connection.readTimeout = 20_000
    connection.instanceFollowRedirects = true
    connection.setRequestProperty("User-Agent", CLIFF_USER_AGENT)
    connection.setRequestProperty("Origin", "https://watchcliff.com")
    connection.setRequestProperty("Referer", "https://watchcliff.com/en/watch/$episodeId")
    connection.setRequestProperty("Accept", "application/json")
    connection.setRequestProperty("Content-Type", "application/json")
    return try {
        connection.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code !in 200..299) throw IOException("CLIFF playback HTTP $code")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

internal fun resolveCliffStreamUrl(episodeId: String): String? =
    parseCliffPlaybackUrl(fetchCliffPlayback(episodeId))

@Composable
internal fun CliffPlayer(
    film: Film,
    startPositionMs: Long = 0L,
    onProgress: (Long, Long) -> Unit = { _, _ -> },
    onEnded: () -> Unit = {}
) {
    var attempt by remember(film.embedUrl) { mutableIntStateOf(0) }
    var streamUrl by remember(film.embedUrl, attempt) { mutableStateOf<String?>(null) }
    var resolveError by remember(film.embedUrl, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(film.embedUrl, attempt) {
        resolveError = null
        streamUrl = null
        runCatching { withContext(Dispatchers.IO) { resolveCliffStreamUrl(film.videoId) } }
            .onSuccess { url ->
                if (url.isNullOrBlank()) resolveError = "Couldn’t find the CLIFF video stream."
                else streamUrl = url
            }
            .onFailure { resolveError = "Couldn’t load the CLIFF player." }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when {
            streamUrl != null -> NativeHlsPlayer(
                streamUrl!!, attempt, onRetry = { attempt++ },
                startPositionMs = startPositionMs,
                onProgress = onProgress,
                onEnded = onEnded
            )
            resolveError != null -> Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(resolveError!!, color = Color.White, modifier = Modifier.padding(16.dp))
                TextButton(onClick = { attempt++ }) { Text("Try again") }
            }
            else -> CircularProgressIndicator(color = Color.White)
        }
    }
}
