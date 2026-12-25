package com.aifilmflix.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

internal fun openLink(context: Context, url: String) {
    launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}

private fun launch(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app available for this action", Toast.LENGTH_SHORT).show()
    }
}

internal fun shareFilm(context: Context, film: Film) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, film.title)
        putExtra(Intent.EXTRA_TEXT, "${film.title} · ${film.channel}\n${film.sourceUrl}")
    }
    launch(context, Intent.createChooser(intent, "Share film"))
}

@Composable
internal fun FilmPlayerScreen(
    film: Film,
    onBack: () -> Unit,
    startPositionMs: Long = 0L,
    preferKhmer: Boolean = true,
    nextEpisode: Film? = null,
    onPlayNext: (() -> Unit)? = null,
    onProgress: (Long, Long) -> Unit = { _, _ -> }
) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val supportsDub = film.khmer != null && film.provider != VideoProvider.CLIFF
    var useKhmer by remember(film.bookmarkId) { mutableStateOf(supportsDub && preferKhmer) }
    var audioNotice by remember(film.bookmarkId) { mutableStateOf<String?>(null) }
    var playbackEnded by remember(film.bookmarkId) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        key(film.bookmarkId) {
            OfficialPlayer(
                film = film,
                useKhmer = useKhmer,
                startPositionMs = startPositionMs,
                onProgress = onProgress,
                onEnded = { playbackEnded = true },
                onKhmerFailed = {
                    useKhmer = false
                    audioNotice = "Khmer audio unavailable; original audio restored."
                },
                onBack = onBack
            )
        }
        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().displayCutoutPadding()
                .padding(8.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
        }
        if (supportsDub) {
            TextButton(
                onClick = { useKhmer = !useKhmer; audioNotice = null },
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().displayCutoutPadding()
                    .padding(8.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(20.dp)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
            ) {
                Text(if (useKhmer) "Khmer" else "Original", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (playbackEnded && nextEpisode != null && onPlayNext != null) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.88f)
            ) {
                Row(
                    Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(
                            "UP NEXT",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Text(
                            listOfNotNull(nextEpisode.episodeLabel, nextEpisode.episodeDisplayTitle.takeIf { it != nextEpisode.title })
                                .joinToString(" · ").ifBlank { nextEpisode.seriesTitle },
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 2
                        )
                    }
                    Button(
                        onClick = {
                            playbackEnded = false
                            onPlayNext()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text("Play next", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { playbackEnded = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Dismiss", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        audioNotice?.let { notice ->
            Text(
                notice,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
                    .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(8.dp)).padding(10.dp),
                color = Color.White,
                fontSize = 12.sp
            )
        }
    }
}

// Keep the inline WebView mounted when the provider supplies its fullscreen view.
private class FullscreenClient : WebChromeClient() {
    var customView by mutableStateOf<View?>(null)
        private set
    private var callback: CustomViewCallback? = null

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        this.callback = callback
        customView = view
    }

    override fun onHideCustomView() {
        val pending = callback
        callback = null
        customView = null
        pending?.onCustomViewHidden()
    }
}

@Composable
private fun FullscreenVideo(client: FullscreenClient) {
    val view = client.customView ?: return
    val window = LocalActivity.current?.window ?: return
    BackHandler { client.onHideCustomView() }
    DisposableEffect(view, window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val previous = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        val host = android.widget.FrameLayout(view.context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(view, -1, -1)
        }
        val root = window.decorView as android.view.ViewGroup
        root.addView(host, -1, -1)
        onDispose {
            host.removeView(view)
            root.removeView(host)
            bars.systemBarsBehavior = previous
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private data class PlayerSnapshot(
    val ready: Boolean = false,
    val playing: Boolean = false,
    val timeMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null
)

private class PlayerBridge(
    private val handler: Handler,
    private val onEvent: (String) -> Unit
) {
    @JavascriptInterface
    fun onPlayerEvent(payload: String) {
        handler.post { onEvent(payload) }
    }
}

private fun parsePlayerSnapshot(raw: String): PlayerSnapshot? = runCatching {
    val json = JSONObject(raw)
    PlayerSnapshot(
        ready = json.optBoolean("ready", false),
        playing = json.optBoolean("playing", false),
        timeMs = (json.optDouble("time", 0.0) * 1000.0).toLong().coerceAtLeast(0L),
        durationMs = (json.optDouble("duration", 0.0) * 1000.0).toLong().coerceAtLeast(0L),
        error = if (json.isNull("error")) null else json.optString("error").takeIf { it.isNotBlank() }
    )
}.getOrNull()

private fun playerWrapperUrl(film: Film): String {
    val provider = if (film.provider == VideoProvider.YOUTUBE) "youtube" else "vimeo"
    return Uri.Builder()
        .scheme("https")
        .authority("appassets.androidplatform.net")
        .path("/assets/player.html")
        .appendQueryParameter("provider", provider)
        .appendQueryParameter("videoId", film.videoId)
        .appendQueryParameter("autoplay", if (film.provider == VideoProvider.YOUTUBE) "0" else "1")
        .build()
        .toString()
}

private fun directEmbedUrl(film: Film): String {
    val url = if (film.provider == VideoProvider.YOUTUBE) {
        film.embedUrl.replace("autoplay=1", "autoplay=0")
    } else film.embedUrl
    if (film.provider != VideoProvider.YOUTUBE && film.provider != VideoProvider.VIMEO) return url
    val params = mutableListOf<String>()
    if (film.provider == VideoProvider.VIMEO && "autoplay=" !in url) params += "autoplay=1"
    if (film.provider == VideoProvider.YOUTUBE) {
        if ("playsinline=" !in url) params += "playsinline=1"
        if ("rel=" !in url) params += "rel=0"
    }
    if (params.isEmpty()) return url
    return url + (if ('?' in url) "&" else "?") + params.joinToString("&")
}

private fun tapWebView(view: WebView, x: Float, y: Float) {
    val now = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
    view.dispatchTouchEvent(down)
    down.recycle()
    view.postDelayed({
        if (view.isAttachedToWindow) {
            val up = MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
            view.dispatchTouchEvent(up)
            up.recycle()
        }
    }, 70L)
}

private fun autoStartYouTube(view: WebView) {
    var attempts = 0
    fun poll() {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) {
            if (attempts++ < 20) view.postDelayed({ poll() }, 300L)
            return
        }
        view.evaluateJavascript(
            "(function(){var v=document.querySelector('video');" +
                "if(!v)return 'none';return v.paused?'paused':'playing';})()"
        ) { result ->
            when (result?.trim('"')) {
                "none" -> if (attempts++ < 20) view.postDelayed({ poll() }, 300L)
                "paused" -> {
                    tapWebView(view, view.width / 2f, view.height / 2f)
                    if (attempts++ < 20) view.postDelayed({ poll() }, 500L)
                }
            }
        }
    }
    view.postDelayed({ poll() }, 400L)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialPlayer(
    film: Film,
    useKhmer: Boolean,
    startPositionMs: Long,
    onProgress: (Long, Long) -> Unit,
    onEnded: () -> Unit,
    onKhmerFailed: (String) -> Unit,
    onBack: () -> Unit
) {
    val supportsDub = film.khmer != null && film.provider != VideoProvider.CLIFF
    if (film.provider == VideoProvider.JY987) {
        Jy987Player(film, startPositionMs, onProgress, onEnded)
    } else if (film.provider == VideoProvider.CLIFF) {
        CliffPlayer(film, startPositionMs, onProgress, onEnded)
    } else if (supportsDub) {
        DubbedPlayer(film, useKhmer, startPositionMs, onProgress, onKhmerFailed)
    } else if (film.provider == VideoProvider.YOUTUBE) {
        YouTubeDirectPlayer(film, onBack)
    } else {
        DirectPlayer(film)
    }
}

private class VideoContainer(context: Context) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val videoWidth = minOf(width, (height * 16f / 9f).toInt())
        val videoHeight = (videoWidth * 9f / 16f).toInt()
        getChildAt(0)?.measure(
            MeasureSpec.makeMeasureSpec(videoWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(videoHeight, MeasureSpec.EXACTLY)
        )
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        val videoWidth = minOf(width, (height * 16f / 9f).toInt())
        val videoHeight = (videoWidth * 9f / 16f).toInt()
        val child = getChildAt(0) ?: return
        val childLeft = (width - videoWidth) / 2
        val childTop = (height - videoHeight) / 2
        child.layout(childLeft, childTop, childLeft + videoWidth, childTop + videoHeight)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeDirectPlayer(film: Film, onBack: () -> Unit) {
    val appContext = LocalContext.current
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chrome = remember { FullscreenClient() }
    FullscreenVideo(chrome)
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val currentOnBack by rememberUpdatedState(onBack)

    DisposableEffect(film.bookmarkId, attempt, failed, activity, lifecycle) {
        val root = activity?.window?.decorView as? android.view.ViewGroup
        if (root == null || failed) return@DisposableEffect onDispose {}
        val density = appContext.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val pageUrl = directEmbedUrl(film)
        val container = FrameLayout(appContext).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val webView = WebView(appContext).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = chrome
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (!request.isForMainFrame) {
                        return !(url.startsWith("https://www.youtube.com/embed/") ||
                            url.startsWith("https://player.vimeo.com/"))
                    }
                    if (url == film.embedUrl || url == pageUrl) return false
                    if (url.startsWith("https://www.youtube.com/embed/")) return false
                    if (request.hasGesture() && request.url.scheme == "https") {
                        openLink(appContext, url)
                    }
                    return true
                }
                override fun onPageFinished(view: WebView, url: String) {
                    view.onResume()
                    autoStartYouTube(view)
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) failed = true
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) failed = true
                }
            }
        }
        val videoBox = VideoContainer(appContext)
        videoBox.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        container.addView(videoBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val backButton = TextView(appContext).apply {
            text = "←"
            textSize = 24f
            setTextColor(android.graphics.Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x99000000.toInt())
            }
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply {
                setMargins(dp(12), dp(40), 0, 0)
            }
            setOnClickListener { currentOnBack() }
        }
        container.addView(backButton)
        root.addView(container)

        val listener = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webView.onPause()
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(listener)
        webView.loadUrl(pageUrl, mapOf("Referer" to "https://${appContext.packageName}/"))
        webView.post { webView.onResume() }

        onDispose {
            lifecycle.removeObserver(listener)
            chrome.onHideCustomView()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.stopLoading()
            webView.onPause()
            webView.destroy()
            root.removeView(container)
        }
    }

    if (failed) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn’t load the player.", color = Color.White)
                TextButton(onClick = { failed = false; attempt++ }) { Text("Try again") }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DirectPlayer(film: Film) {
    val appContext = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chrome = remember { FullscreenClient() }
    FullscreenVideo(chrome)
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt, lifecycle) {
        var failed by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            val videoWidth = minOf(maxWidth, maxHeight * 16f / 9f)
            val videoHeight = videoWidth * 9f / 16f
            if (maxWidth < 200.dp) {
                Text("Player unavailable", Modifier.padding(12.dp), color = Color.White)
            } else if (failed) {
                Column(Modifier.size(videoWidth, videoHeight), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn’t load the player.", color = Color.White)
                    TextButton(onClick = { attempt++ }) { Text("Try again") }
                }
            } else {
                val pageUrl = directEmbedUrl(film)
                val observer = remember { mutableStateOf<LifecycleEventObserver?>(null) }
                AndroidView(
                    modifier = Modifier.width(videoWidth).height(videoHeight),
                    factory = { context ->
                        WebView(context).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mediaPlaybackRequiresUserGesture = false
                            webChromeClient = chrome
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url.toString()
                                    if (!request.isForMainFrame) {
                                        return !(url.startsWith("https://player.vimeo.com/"))
                                    }
                                    if (url == film.embedUrl || url == pageUrl) return false
                                    if (url.startsWith("https://player.vimeo.com/")) return false
                                    if (request.hasGesture() && request.url.scheme == "https") {
                                        openLink(context, url)
                                    }
                                    return true
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    view.onResume()
                                    loading = false
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) failed = true
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (request.isForMainFrame) failed = true
                                }
                            }
                            val listener = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_PAUSE -> onPause()
                                    Lifecycle.Event.ON_RESUME -> onResume()
                                    else -> Unit
                                }
                            }
                            observer.value = listener
                            lifecycle.addObserver(listener)
                            loadUrl(pageUrl, mapOf("Referer" to "https://${context.packageName}/"))
                            post { onResume() }
                        }
                    },
                    onRelease = { player ->
                        observer.value?.let { lifecycle.removeObserver(it) }
                        chrome.onHideCustomView()
                        player.webChromeClient = null
                        player.webViewClient = WebViewClient()
                        player.stopLoading()
                        player.onPause()
                        player.destroy()
                    }
                )
            }
            if (loading && !failed) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DubbedPlayer(
    film: Film,
    useKhmer: Boolean,
    startPositionMs: Long,
    onProgress: (Long, Long) -> Unit,
    onKhmerFailed: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chrome = remember { FullscreenClient() }
    FullscreenVideo(chrome)
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var pageLoaded by remember { mutableStateOf(false) }
    var resumed by remember(film.bookmarkId, attempt) { mutableStateOf(false) }
    var youtubeStarted by remember(film.bookmarkId, attempt) { mutableStateOf(false) }
    var lastReportedTime by remember(film.bookmarkId, attempt) { mutableLongStateOf(-1L) }
    var lastReportedPlaying by remember(film.bookmarkId, attempt) { mutableStateOf<Boolean?>(null) }
    val webViewState = remember { mutableStateOf<WebView?>(null) }
    val statusState = remember { mutableStateOf(PlayerSnapshot()) }
    val snapshot = statusState.value
    val currentOnProgress by rememberUpdatedState(onProgress)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember(statusState) {
        PlayerBridge(mainHandler) { payload ->
            parsePlayerSnapshot(payload)?.let { statusState.value = it }
        }
    }
    val assetLoader = remember(context) {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }
    val isCliff = film.provider == VideoProvider.CLIFF
    val wrapperUrl = remember(film.bookmarkId) {
        if (isCliff) film.embedUrl else playerWrapperUrl(film)
    }
    val cliffBridgeJs = remember(context) {
        if (isCliff) {
            runCatching {
                context.assets.open("cliff_bridge.js").bufferedReader().use { it.readText() }
            }.getOrNull()
        } else null
    }
    val cliffCleanJs = remember(context) {
        if (isCliff) {
            runCatching {
                context.assets.open("cliff_clean.js").bufferedReader().use { it.readText() }
            }.getOrNull()
        } else null
    }
    val currentOnKhmerFailed by rememberUpdatedState(onKhmerFailed)
    val audioPlayerState = remember { mutableStateOf<MediaPlayer?>(null) }
    var audioPrepared by remember { mutableStateOf(false) }
    var audioEnded by remember { mutableStateOf(false) }
    var audioDurationMs by remember { mutableStateOf(0L) }
    val audioUrl = film.khmer?.audioUrl

    LaunchedEffect(snapshot.error) {
        if (snapshot.error != null) failed = true
    }

    LaunchedEffect(pageLoaded, useKhmer, webViewState.value) {
        if (pageLoaded) {
            webViewState.value?.evaluateJavascript(
                "window.setKhmerMode(${if (useKhmer) "true" else "false"});",
                null
            )
        }
    }

    LaunchedEffect(pageLoaded, snapshot.ready, webViewState.value) {
        if (!pageLoaded || !snapshot.ready || youtubeStarted || isCliff ||
            film.provider != VideoProvider.YOUTUBE
        ) return@LaunchedEffect
        val webView = webViewState.value ?: return@LaunchedEffect
        webView.postDelayed({
            if (webView.isAttachedToWindow && webView.width > 0 && webView.height > 0) {
                tapWebView(webView, webView.width / 2f, webView.height / 2f)
            }
        }, 350L)
        youtubeStarted = true
    }

    LaunchedEffect(pageLoaded, snapshot.ready) {
        if (!pageLoaded || !snapshot.ready || resumed || startPositionMs < 3_000L) return@LaunchedEffect
        val seconds = String.format(Locale.US, "%.3f", startPositionMs / 1000.0)
        val script = if (isCliff) {
            "(function(){var v=document.querySelector('.cliff-player video')||document.querySelector('video');" +
                "if(v){v.currentTime=$seconds;}})();"
        } else {
            "window.seekTo($seconds);"
        }
        webViewState.value?.evaluateJavascript(script, null)
        resumed = true
    }

    LaunchedEffect(snapshot.ready, snapshot.playing, snapshot.timeMs, snapshot.durationMs) {
        if (!snapshot.ready || snapshot.durationMs <= 0L || snapshot.timeMs <= 0L) return@LaunchedEffect
        val delta = abs(snapshot.timeMs - lastReportedTime)
        val wasPlaying = lastReportedPlaying
        val shouldReport = lastReportedTime < 0L || delta >= 5_000L ||
            (wasPlaying != null && wasPlaying != snapshot.playing)
        if (shouldReport) {
            lastReportedTime = snapshot.timeMs
            lastReportedPlaying = snapshot.playing
            currentOnProgress(snapshot.timeMs, snapshot.durationMs)
        }
    }

    DisposableEffect(film.bookmarkId, useKhmer, audioUrl) {
        audioPlayerState.value?.let { runCatching { it.release() } }
        audioPlayerState.value = null
        audioPrepared = false
        audioEnded = false
        audioDurationMs = 0L
        if (!useKhmer || audioUrl.isNullOrBlank()) {
            return@DisposableEffect onDispose {}
        }
        val player = MediaPlayer()
        audioPlayerState.value = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(audioUrl)
            player.setOnPreparedListener { prepared ->
                if (audioPlayerState.value === prepared) {
                    audioPrepared = true
                    audioDurationMs = prepared.duration.toLong().coerceAtLeast(0L)
                }
            }
            player.setOnCompletionListener { audioEnded = true }
            player.setOnErrorListener { _, what, extra ->
                currentOnKhmerFailed("audio_error_${what}_${extra}")
                true
            }
            player.prepareAsync()
        } catch (_: Exception) {
            runCatching { player.release() }
            audioPlayerState.value = null
            currentOnKhmerFailed("audio_load_failed")
        }
        onDispose {
            if (audioPlayerState.value === player) audioPlayerState.value = null
            audioPrepared = false
            audioEnded = false
            runCatching { player.release() }
        }
    }

    LaunchedEffect(useKhmer, audioPrepared, audioEnded, snapshot.playing, snapshot.timeMs) {
        val player = audioPlayerState.value ?: return@LaunchedEffect
        if (!useKhmer) {
            runCatching { if (player.isPlaying) player.pause() }
            return@LaunchedEffect
        }
        if (!audioPrepared) return@LaunchedEffect
        runCatching {
            if (!snapshot.playing) {
                if (player.isPlaying) player.pause()
                return@runCatching
            }
            val videoMs = snapshot.timeMs.coerceAtLeast(0L)
            if (audioEnded) {
                if (audioDurationMs > 0L && videoMs < audioDurationMs - 1500L) {
                    audioEnded = false
                } else {
                    return@runCatching
                }
            }
            val audioMs = player.currentPosition.toLong()
            if (!player.isPlaying) {
                player.seekTo(videoMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                player.start()
            } else if (abs(audioMs - videoMs) > 500L) {
                player.seekTo(videoMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val videoWidth = minOf(maxWidth, maxHeight * 16f / 9f)
        val videoHeight = videoWidth * 9f / 16f
        if (maxWidth < 200.dp) {
            Text("Player unavailable", Modifier.padding(12.dp), color = Color.White)
        } else if (failed) {
            Column(Modifier.size(videoWidth, videoHeight), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn’t load the player.", color = Color.White)
                TextButton(onClick = {
                    failed = false
                    pageLoaded = false
                    webViewState.value = null
                    statusState.value = PlayerSnapshot()
                    attempt++
                }) { Text("Try again") }
            }
        } else {
            key(attempt, lifecycle) {
                val observer = remember { mutableStateOf<LifecycleEventObserver?>(null) }
                AndroidView(
                    modifier = Modifier.width(videoWidth).height(videoHeight),
                    factory = { viewContext ->
                        WebView(viewContext).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mediaPlaybackRequiresUserGesture = false
                            webChromeClient = chrome
                            addJavascriptInterface(bridge, "NovaPlayer")
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    return assetLoader.shouldInterceptRequest(request.url)
                                }
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url.toString()
                                    if (url.startsWith("https://appassets.androidplatform.net/")) return false
                                    if (!request.isForMainFrame) {
                                        return !(url.startsWith("https://www.youtube.com/embed/") ||
                                            url.startsWith("https://player.vimeo.com/"))
                                    }
                                    if (isCliff && url == film.embedUrl) return false
                                    if (request.hasGesture() && request.url.scheme == "https") openLink(viewContext, url)
                                    return true
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    view.onResume()
                                    if (isCliff) {
                                        cliffCleanJs?.let { view.evaluateJavascript(it, null) }
                                    }
                                    val bridge = cliffBridgeJs
                                    if (isCliff && bridge != null) {
                                        view.evaluateJavascript(bridge) {
                                            pageLoaded = true
                                            view.evaluateJavascript(
                                                "window.setKhmerMode(${if (useKhmer) "true" else "false"});",
                                                null
                                            )
                                        }
                                    } else {
                                        pageLoaded = true
                                    }
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) failed = true
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (request.isForMainFrame) failed = true
                                }
                            }
                            val listener = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_PAUSE -> {
                                        onPause()
                                        audioPlayerState.value?.let { audio ->
                                            runCatching { if (audio.isPlaying) audio.pause() }
                                        }
                                    }
                                    Lifecycle.Event.ON_RESUME -> onResume()
                                    else -> Unit
                                }
                            }
                            observer.value = listener
                            lifecycle.addObserver(listener)
                            if (isCliff) {
                                loadUrl(wrapperUrl, mapOf("Referer" to "https://watchcliff.com/"))
                            } else {
                                loadUrl(wrapperUrl, mapOf("Referer" to "https://${viewContext.packageName}/"))
                            }
                            post { onResume() }
                        }
                    },
                    update = { webViewState.value = it },
                    onRelease = { player ->
                        observer.value?.let { lifecycle.removeObserver(it) }
                        if (webViewState.value === player) webViewState.value = null
                        pageLoaded = false
                        chrome.onHideCustomView()
                        player.removeJavascriptInterface("NovaPlayer")
                        player.webChromeClient = null
                        player.webViewClient = WebViewClient()
                        player.stopLoading()
                        player.onPause()
                        player.destroy()
                    }
                )
            }
        }
        if (!snapshot.ready && !failed) {
            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
        }
    }
}
