package com.aifilmflix.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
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

private fun share(context: Context, film: Film) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, film.title)
        putExtra(Intent.EXTRA_TEXT, "${film.title} · ${film.channel}\n${film.sourceUrl}")
    }
    launch(context, Intent.createChooser(intent, "Share film"))
}

@Composable
internal fun FilmPlayerScreen(film: Film, saved: Boolean, onBack: () -> Unit, onToggleSave: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Now playing", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                BookmarkButton(film, saved, onToggleSave)
                IconButton(onClick = { share(context, film) }) { Icon(Icons.Default.Share, "Share") }
            }
            key(film.bookmarkId) { OfficialPlayer(film) }
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(film.title, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp)
                if (film.genre.isNotBlank()) Text(film.genre, color = MaterialTheme.colorScheme.primary)
                Text("${film.provider.label} channel · ${film.channel}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                film.description?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (film.score != null || film.views != null) {
                    Text(buildList {
                        film.score?.let { add("AFF score $it") }
                        film.views?.let { add("$it views") }
                    }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                OutlinedButton(onClick = { openLink(context, film.sourceUrl) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open in ${film.provider.label}")
                }
            }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialPlayer(film: Film) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chrome = remember { FullscreenClient() }
    FullscreenVideo(chrome)
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt, lifecycle) {
        var failed by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        BoxWithConstraints(Modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val height = (maxWidth * 9f / 16f).coerceIn(200.dp, 440.dp)
            if (maxWidth < 200.dp) {
                Text("Open in ${film.provider.label} below to watch.", Modifier.padding(12.dp))
            } else if (failed) {
                Column(Modifier.height(height), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn’t load the player.")
                    TextButton(onClick = { attempt++ }) { Text("Try again") }
                }
            } else {
                val observer = remember { mutableStateOf<LifecycleEventObserver?>(null) }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(height),
                    factory = { context ->
                        WebView(context).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mediaPlaybackRequiresUserGesture = true
                            webChromeClient = chrome
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame || request.url.toString() == film.embedUrl) return false
                                    if (request.hasGesture() && request.url.scheme == "https") {
                                        openLink(context, request.url.toString())
                                    }
                                    return true
                                }
                                override fun onPageFinished(view: WebView, url: String) { loading = false }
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
                            // Direct YouTube embeds identify the app by its package name;
                            // Bilibili's outside-player accepts the source site's referer.
                            val referer = if (film.provider == VideoProvider.BILIBILI) {
                                "https://juxiaoman.com/"
                            } else {
                                "https://${context.packageName}/"
                            }
                            loadUrl(film.embedUrl, mapOf("Referer" to referer))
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
        }
        if (loading && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
