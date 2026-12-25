package com.aifilmflix.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

private const val JY987_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
private val IFRAME_SRC_RE = Regex(
    """<iframe\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""",
    RegexOption.IGNORE_CASE
)

internal fun queryParameter(url: String, name: String): String? {
    val query = url.substringAfter('?', "")
    if (query.isEmpty()) return null
    for (part in query.split('&')) {
        val separator = part.indexOf('=')
        if (separator <= 0) continue
        val key = URLDecoder.decode(part.substring(0, separator), "UTF-8")
        if (key == name) return URLDecoder.decode(part.substring(separator + 1), "UTF-8")
    }
    return null
}

internal fun parseJy987StreamUrl(embedHtml: String): String? {
    val normalized = embedHtml.replace("&amp;", "&")
    val iframeSrc = IFRAME_SRC_RE.findAll(normalized)
        .map { it.groupValues[1] }
        .firstOrNull { it.contains("abplayer", ignoreCase = true) }
        ?: return null
    val stream = queryParameter(iframeSrc, "url") ?: return null
    return stream.takeIf { it.startsWith("https://") }
}

private fun fetchJy987Embed(embedUrl: String): String {
    val connection = URL(embedUrl).openConnection() as HttpURLConnection
    connection.requestMethod = "GET"
    connection.connectTimeout = 15_000
    connection.readTimeout = 20_000
    connection.instanceFollowRedirects = true
    connection.setRequestProperty("User-Agent", JY987_USER_AGENT)
    connection.setRequestProperty("Referer", "https://jy987.com/")
    connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
    connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
    return try {
        val code = connection.responseCode
        if (code !in 200..299) throw IOException("JY987 embed HTTP $code")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

internal fun resolveJy987StreamUrl(embedUrl: String): String? =
    parseJy987StreamUrl(fetchJy987Embed(embedUrl))

@Composable
internal fun Jy987Player(film: Film) {
    var attempt by remember(film.embedUrl) { mutableIntStateOf(0) }
    var streamUrl by remember(film.embedUrl, attempt) { mutableStateOf<String?>(null) }
    var resolveError by remember(film.embedUrl, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(film.embedUrl, attempt) {
        resolveError = null
        streamUrl = null
        runCatching { withContext(Dispatchers.IO) { resolveJy987StreamUrl(film.embedUrl) } }
            .onSuccess { url ->
                if (url.isNullOrBlank()) resolveError = "Couldn’t find the JY987 video stream."
                else streamUrl = url
            }
            .onFailure { resolveError = "Couldn’t load the JY987 player." }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when {
            streamUrl != null -> NativeHlsPlayer(streamUrl!!, attempt, onRetry = { attempt++ })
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

@Composable
internal fun NativeHlsPlayer(url: String, attempt: Int, onRetry: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var playbackError by remember(url, attempt) { mutableStateOf<String?>(null) }
    val exoPlayer = remember(url, attempt) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(exoPlayer, lifecycle, url, attempt) {
        var resumePlayback = false
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = "Playback failed."
            }
        }
        exoPlayer.addListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumePlayback = exoPlayer.playWhenReady
                    exoPlayer.pause()
                }
                Lifecycle.Event.ON_RESUME -> if (resumePlayback) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    player = exoPlayer
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            update = { it.player = exoPlayer }
        )
        playbackError?.let { message ->
            Column(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(message, color = Color.White)
                TextButton(onClick = onRetry) { Text("Try again") }
            }
        }
    }
}
