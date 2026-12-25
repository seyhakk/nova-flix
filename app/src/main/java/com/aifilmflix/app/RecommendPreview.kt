package com.aifilmflix.app

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MutedAutoplayPreview(film: Film, modifier: Modifier = Modifier) {
    when (film.provider) {
        VideoProvider.YOUTUBE -> WebPreview(youtubePreviewUrl(film.videoId), modifier)
        VideoProvider.VIMEO -> WebPreview(vimeoPreviewUrl(film.videoId), modifier)
        VideoProvider.CLIFF, VideoProvider.JY987 -> NativePreview(film, modifier)
    }
}

private fun youtubePreviewUrl(videoId: String): String =
    "https://www.youtube.com/embed/$videoId" +
        "?autoplay=1&mute=1&controls=0&loop=1&playlist=$videoId" +
        "&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&fs=0&disablekb=1"

private fun vimeoPreviewUrl(videoId: String): String =
    "https://player.vimeo.com/video/$videoId" +
        "?autoplay=1&muted=1&loop=1&background=1&controls=0" +
        "&title=0&byline=0&portrait=0&badge=0&vimeo_logo=0&dnt=1&playsinline=1&pip=0"

@Composable
private fun NativePreview(film: Film, modifier: Modifier) {
    var streamUrl by remember(film.bookmarkId) { mutableStateOf<String?>(null) }
    LaunchedEffect(film.bookmarkId) {
        streamUrl = withContext(Dispatchers.IO) {
            runCatching {
                if (film.provider == VideoProvider.CLIFF) {
                    resolveCliffStreamUrl(film.videoId)
                } else {
                    resolveJy987StreamUrl(film.embedUrl)
                }
            }.getOrNull()
        }
    }
    streamUrl?.let { NativeMutedVideo(it, modifier) }
}

@Composable
private fun NativeMutedVideo(url: String, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var firstFrame by remember(url) { mutableStateOf(false) }
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player, lifecycle, url) {
        var resume = true
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrame = true
            }
        }
        player.addListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resume = player.playWhenReady
                    player.pause()
                }
                Lifecycle.Event.ON_RESUME -> if (resume) player.play()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    Box(modifier.graphicsLayer { alpha = if (firstFrame) 1f else 0f }) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setOnTouchListener { _, _ -> true }
                }
            },
            update = { it.player = player }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPreview(url: String, modifier: Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shown by remember(url) { mutableStateOf(false) }
    val observerRef = remember { mutableStateOf<LifecycleEventObserver?>(null) }
    AndroidView(
        modifier = modifier.graphicsLayer { alpha = if (shown) 1f else 0f },
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url.toString()
                        return !(target.startsWith("https://www.youtube.com/embed/") ||
                            target.startsWith("https://player.vimeo.com/video/"))
                    }

                    override fun onPageFinished(view: WebView, loadedUrl: String) {
                        view.postDelayed({ shown = true }, 700L)
                    }
                }
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> onPause()
                        Lifecycle.Event.ON_RESUME -> onResume()
                        else -> Unit
                    }
                }
                observerRef.value = observer
                lifecycle.addObserver(observer)
                setOnTouchListener { _, _ -> true }
                loadUrl(url, mapOf("Referer" to "https://${context.packageName}/"))
            }
        },
        onRelease = { view ->
            observerRef.value?.let { lifecycle.removeObserver(it) }
            observerRef.value = null
            view.stopLoading()
            view.onPause()
            view.destroy()
        }
    )
}
