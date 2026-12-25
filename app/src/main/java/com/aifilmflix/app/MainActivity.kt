package com.aifilmflix.app

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random

private val NovaDarkColors = darkColorScheme(
    background = Color(0xFF0D0B14), surface = Color(0xFF17131F),
    primary = Color(0xFFC1A5FF), onPrimary = Color(0xFF280C52), secondary = Color(0xFFF784BD),
    onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFFBCB5C9),
    primaryContainer = Color(0xFF33234C), onPrimaryContainer = Color.White
)

private val NovaLightColors = lightColorScheme(
    background = Color(0xFFF8F5FF), surface = Color(0xFFFFFFFF),
    primary = Color(0xFF6A45D8), onPrimary = Color.White, secondary = Color(0xFFB53B7C),
    onBackground = Color(0xFF1D1727), onSurface = Color(0xFF1D1727), onSurfaceVariant = Color(0xFF686078),
    primaryContainer = Color(0xFFE9DEFD), onPrimaryContainer = Color(0xFF2A0E52)
)

internal val NovaColors: ColorScheme
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent { NovaFlixApp() }
    }
}

private enum class Tab { Home, Recommend, Discover, Settings }

@Composable
private fun NovaFlixApp() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val prefs = remember { context.getSharedPreferences("nova_flix", Context.MODE_PRIVATE) }
    var themeMode by remember { mutableStateOf(prefs.getString("theme_mode", "system") ?: "system") }
    val darkTheme = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    SideEffect {
        val window = activity?.window ?: return@SideEffect
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = !darkTheme
        bars.isAppearanceLightNavigationBars = !darkTheme
    }
    MaterialTheme(colorScheme = if (darkTheme) NovaDarkColors else NovaLightColors) {
        val repository = remember { CatalogRepository(context) }
        val original = remember { prefs.getStringSet("watchlist", emptySet()).orEmpty().toSet() }
        var saved by remember { mutableStateOf(migrateBookmarks(original)) }
        var feed by remember { mutableStateOf(seedCatalog) }
        var refreshing by remember { mutableStateOf(false) }
        var refreshError by remember { mutableStateOf<String?>(null) }
        var shuffleSeed by remember { mutableStateOf(System.nanoTime()) }
        var watchTimeMs by remember { mutableStateOf(prefs.getLong("watch_time_ms", 0L)) }
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(prefs) {
            if (saved != original) prefs.edit().putStringSet("watchlist", saved).apply()
        }
        LaunchedEffect(Unit) {
            val cached = withContext(Dispatchers.IO) { repository.cached() }
            if (cached != null) {
                feed = cached
                saved = migrateBookmarks(saved, cached)
            }
            if (cached == null || repository.isStale()) {
                refreshing = true
            }
        }
        fun refreshCatalog() {
            if (refreshing) return
            refreshing = true
            refreshError = null
        }
        LaunchedEffect(refreshing) {
            if (!refreshing) return@LaunchedEffect
            repository.refresh().onSuccess { updated ->
                feed = updated
                saved = migrateBookmarks(saved, updated)
            }.onFailure { error ->
                refreshError = error.message ?: "Could not refresh catalog"
            }
            refreshing = false
            shuffleSeed = System.nanoTime()
        }
        LaunchedEffect(refreshError) {
            refreshError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
        var tab by rememberSaveable { mutableStateOf(Tab.Home) }
        var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var playingId by rememberSaveable { mutableStateOf<String?>(null) }
        var query by rememberSaveable { mutableStateOf("") }
        var genre by rememberSaveable { mutableStateOf<String?>(null) }
        var progress by remember { mutableStateOf(decodePlaybackProgress(prefs.getString("playback_progress", null))) }
        var history by remember { mutableStateOf(decodeWatchHistory(prefs.getString("watch_history", null))) }
        var preferKhmerAudio by remember { mutableStateOf(prefs.getBoolean("prefer_khmer_audio", true)) }
        var adsRemoved by remember { mutableStateOf(prefs.getBoolean("ads_removed", false)) }
        val screens = rememberSaveableStateHolder()
        val selected = selectedId?.let { feed.filmsById[it] ?: seedCatalog.filmsById[it] }
        val playing = playingId?.let { feed.filmsById[it] ?: seedCatalog.filmsById[it] }

        fun addWatchTime(elapsedMs: Long) {
            val safe = elapsedMs.coerceIn(0L, 4 * 60 * 60 * 1000L)
            if (safe <= 0L) return
            watchTimeMs += safe
            prefs.edit().putLong("watch_time_ms", watchTimeMs).apply()
        }
        DisposableEffect(playing != null, lifecycleOwner) {
            val lifecycle = lifecycleOwner.lifecycle
            var startedAt = if (playing != null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                SystemClock.elapsedRealtime()
            } else 0L
            fun flush() {
                if (startedAt == 0L) return
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                startedAt = 0L
                addWatchTime(elapsed)
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        if (playing != null && startedAt == 0L) startedAt = SystemClock.elapsedRealtime()
                    }
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> flush()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                flush()
            }
        }

        fun toggle(film: Film) {
            saved = toggleBookmark(saved, film)
            prefs.edit().putStringSet("watchlist", saved).apply()
        }
        fun openDetails(film: Film) { selectedId = film.bookmarkId }
        fun play(film: Film) {
            val updatedHistory = markWatchHistoryStarted(history, film.bookmarkId)
            if (updatedHistory != history) {
                history = updatedHistory
                prefs.edit().putString("watch_history", encodeWatchHistory(updatedHistory)).apply()
            }
            selectedId = film.bookmarkId
            playingId = film.bookmarkId
        }
        fun saveProgress(film: Film, timeMs: Long, durationMs: Long) {
            val updatedHistory = recordWatchHistory(history, film.bookmarkId, timeMs, durationMs)
            if (updatedHistory != history) {
                history = updatedHistory
                prefs.edit().putString("watch_history", encodeWatchHistory(updatedHistory)).apply()
            }
            val updated = recordPlaybackProgress(progress, film.bookmarkId, timeMs, durationMs)
            if (updated == progress) return
            progress = updated
            prefs.edit().putString("playback_progress", encodePlaybackProgress(updated)).apply()
        }
        fun browse(filter: String?) {
            query = ""
            genre = filter
            screens.removeState(Tab.Discover.name)
            tab = Tab.Discover
        }

        Surface(
            Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            if (playing != null) {
                val next = nextEpisode(feed, playing)
                BackHandler { playingId = null }
                FilmPlayerScreen(
                    film = playing,
                    onBack = { playingId = null },
                    startPositionMs = progress[playing.bookmarkId]?.timeMs ?: 0L,
                    preferKhmer = preferKhmerAudio,
                    nextEpisode = next,
                    onPlayNext = { next?.let(::play) },
                    onProgress = { timeMs, durationMs -> saveProgress(playing, timeMs, durationMs) }
                )
            } else if (selected != null) {
                BackHandler { selectedId = null }
                key(selected.bookmarkId) {
                    FilmDetailScreen(
                        film = selected,
                        catalog = feed,
                        saved = selected.bookmarkId in saved,
                        progress = progress[selected.bookmarkId],
                        history = history,
                        onBack = { selectedId = null },
                        onPlay = { play(selected) },
                        onPlayFilm = ::play,
                        onToggleSave = { toggle(selected) },
                        onSelectFilm = ::openDetails,
                        onBrowseGenre = {
                            selectedId = null
                            browse(it)
                        }
                    )
                }
            } else {
                BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }
                Scaffold(bottomBar = { AppNavigation(tab) { tab = it } }) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        screens.SaveableStateProvider(tab.name) {
                            when (tab) {
                                Tab.Home -> HomeScreen(
                                    feed = feed,
                                    saved = saved,
                                    progress = progress,
                                    history = history,
                                    watchTimeMs = watchTimeMs,
                                    shuffleSeed = shuffleSeed,
                                    refreshing = refreshing,
                                    onRefresh = ::refreshCatalog,
                                    toggle = ::toggle,
                                    openDetails = ::openDetails,
                                    play = ::play,
                                    browse = ::browse,
                                    openSettings = { tab = Tab.Settings }
                                )
                                Tab.Recommend -> RecommendScreen(feed, saved, ::toggle, ::openDetails, ::play)
                                Tab.Discover -> DiscoverScreen(
                                    feed = feed,
                                    query = query,
                                    onQuery = { query = it },
                                    genre = genre,
                                    onGenre = { genre = it },
                                    shuffleSeed = shuffleSeed,
                                    refreshing = refreshing,
                                    onRefresh = ::refreshCatalog,
                                    saved = saved,
                                    toggle = ::toggle,
                                    watch = ::openDetails
                                )
                                Tab.Settings -> SettingsScreen(
                                    feed = feed,
                                    saved = saved,
                                    history = history,
                                    onToggleSave = ::toggle,
                                    onOpenDetails = ::openDetails,
                                    onPlay = ::play,
                                    onClearHistory = {
                                        history = emptyMap()
                                        prefs.edit().remove("watch_history").apply()
                                    },
                                    themeMode = themeMode,
                                    onThemeModeChange = { mode ->
                                        themeMode = mode
                                        prefs.edit().putString("theme_mode", mode).apply()
                                    },
                                    preferKhmerAudio = preferKhmerAudio,
                                    onPreferKhmerAudioChange = { enabled ->
                                        preferKhmerAudio = enabled
                                        prefs.edit().putBoolean("prefer_khmer_audio", enabled).apply()
                                    },
                                    adsRemoved = adsRemoved,
                                    onRemoveAds = {
                                        Toast.makeText(
                                            context,
                                            "Ads and Google Play purchases are not enabled in this build yet.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    },
                                    onRestorePurchase = {
                                        Toast.makeText(
                                            context,
                                            "Google Play purchases are not enabled in this build yet.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    },
                                    browse = { browse(null) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppNavigation(tab: Tab, onSelect: (Tab) -> Unit) {
    NavigationBar(containerColor = NovaColors.surface) {
        Tab.entries.forEach { item ->
            val icon = when (item) {
                Tab.Home -> Icons.Default.Home
                Tab.Recommend -> Icons.Default.PlayCircle
                Tab.Discover -> Icons.Default.Explore
                Tab.Settings -> Icons.Default.Settings
            }
            NavigationBarItem(selected = item == tab, onClick = { onSelect(item) },
                icon = { Icon(icon, null) }, label = { Text(item.name) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = NovaColors.primary,
                    selectedTextColor = NovaColors.primary,
                    indicatorColor = NovaColors.primaryContainer,
                    unselectedIconColor = NovaColors.onSurfaceVariant,
                    unselectedTextColor = NovaColors.onSurfaceVariant
                ))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    feed: CatalogFeed,
    saved: Set<String>,
    progress: Map<String, PlaybackProgress>,
    history: Map<String, WatchHistoryEntry>,
    watchTimeMs: Long,
    shuffleSeed: Long,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    toggle: (Film) -> Unit,
    openDetails: (Film) -> Unit,
    play: (Film) -> Unit,
    browse: (String?) -> Unit,
    openSettings: () -> Unit
) {
    val fallbackSlideshow = remember(feed.films, shuffleSeed) {
        feed.slideshowPicksCached.shuffled(Random(shuffleSeed))
    }
    val personalizedSlideshow by produceState(
        initialValue = emptyList<Film>(),
        feed.films,
        history,
        saved,
        shuffleSeed
    ) {
        value = withContext(Dispatchers.Default) {
            personalizedPicks(feed, history, saved, 8, shuffleSeed)
        }
    }
    val slideshow = personalizedSlideshow.ifEmpty { fallbackSlideshow }
    val continueFilm = continueWatching(feed, progress, limit = 1).firstOrNull()
    val lastHistoryFilm = remember(feed.films, history) {
        history.entries.maxByOrNull { it.value.updatedAt }?.key?.let {
            feed.filmsById[it] ?: seedCatalog.filmsById[it]
        }
    }
    val similarPicks by produceState(
        initialValue = emptyList<Film>(),
        feed.films,
        lastHistoryFilm?.bookmarkId
    ) {
        val last = lastHistoryFilm ?: return@produceState
        value = withContext(Dispatchers.Default) { similarFilms(feed, last, 12) }
    }
    val khmerPicks = remember(feed.films, shuffleSeed) {
        feed.films.asSequence()
            .filter { it.hasPlayableKhmer }
            .shuffled(Random(shuffleSeed))
            .take(12)
            .toList()
    }
    val ratedRow = feed.topRatedPicks

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("NOVA", fontWeight = FontWeight.Black, fontSize = 23.sp, letterSpacing = 1.sp)
                    Text("FLIX", color = NovaColors.secondary, fontWeight = FontWeight.Black, fontSize = 23.sp, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { browse(null) }) { Icon(Icons.Default.Search, "Search films") }
                }
            }
            if (slideshow.isNotEmpty()) {
                item {
                    RecommendationSlideshow(
                        films = slideshow,
                        personalized = personalizedSlideshow.isNotEmpty(),
                        saved = saved,
                        toggle = toggle,
                        play = play,
                        openDetails = openDetails
                    )
                }
            }
            if (continueFilm != null) {
                item {
                    ContinueWatchingSection(
                        film = continueFilm,
                        progress = progress[continueFilm.bookmarkId] ?: PlaybackProgress(0L, 0L, 0L),
                        onPlay = { play(continueFilm) },
                        onDetails = { openDetails(continueFilm) },
                        onHistory = openSettings
                    )
                }
            }
            item {
                DashboardStats(
                    watchTimeMs = watchTimeMs,
                    savedCount = saved.size,
                    historyCount = history.size,
                    onOpenSettings = openSettings
                )
            }
            if (similarPicks.isNotEmpty()) {
                item {
                    SmartShelf("More like this", similarPicks, saved, progress, toggle, openDetails)
                }
            }
            if (ratedRow.isNotEmpty()) {
                item {
                    SmartShelf("Top picks", ratedRow, saved, progress, toggle, openDetails)
                }
            }
            if (khmerPicks.isNotEmpty()) {
                item {
                    SmartShelf("Khmer dubbed", khmerPicks, saved, progress, toggle, openDetails)
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingSection(
    film: Film,
    progress: PlaybackProgress,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    onHistory: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Continue watching", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onHistory, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("History", fontSize = 13.sp)
            }
        }
        Box(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(205.dp)
                .clip(RoundedCornerShape(18.dp)).clickable(onClick = onPlay)
        ) {
            Artwork(film, Modifier.matchParentSize(), highQuality = true)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.92f))
            )))
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    film.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    lineHeight = 25.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${formatDuration(progress.timeMs)} / ${formatDuration(progress.durationMs)}",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 12.sp
                )
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = NovaColors.secondary,
                    trackColor = Color.White.copy(alpha = 0.22f)
                )
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF0D0B14)
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                        Text("Resume", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onDetails,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Text("Details", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardStats(
    watchTimeMs: Long,
    savedCount: Int,
    historyCount: Int,
    onOpenSettings: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Your dashboard",
            Modifier.padding(horizontal = 20.dp),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DashboardStatCard(
                label = "Watch time",
                value = formatWatchTime(watchTimeMs),
                icon = Icons.Default.Schedule,
                modifier = Modifier.weight(1f)
            )
            DashboardStatCard(
                label = "Saved",
                value = savedCount.toString(),
                icon = Icons.Default.Bookmark,
                modifier = Modifier.weight(1f),
                onClick = onOpenSettings
            )
            DashboardStatCard(
                label = "History",
                value = historyCount.toString(),
                icon = Icons.Default.History,
                modifier = Modifier.weight(1f),
                onClick = onOpenSettings
            )
        }
    }
}

@Composable
private fun DashboardStatCard(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(NovaColors.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, null, tint = NovaColors.primary, modifier = Modifier.size(19.dp))
        Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
        Text(label, color = NovaColors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun RecommendationSlideshow(
    films: List<Film>,
    personalized: Boolean,
    saved: Set<String>,
    toggle: (Film) -> Unit,
    play: (Film) -> Unit,
    openDetails: (Film) -> Unit
) {
    val pager = rememberPagerState(pageCount = { films.size })
    LaunchedEffect(films) {
        if (films.size <= 1) return@LaunchedEffect
        while (true) {
            delay(4500L)
            if (!pager.isScrollInProgress) {
                pager.animateScrollToPage((pager.currentPage + 1) % films.size)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalPager(state = pager, contentPadding = PaddingValues(horizontal = 20.dp), pageSpacing = 12.dp) { page ->
            val film = films[page]
            FeaturedCard(
                film = film,
                eyebrow = if (personalized) "PICKED FOR YOU" else "RECOMMENDED",
                saved = film.bookmarkId in saved,
                toggle = { toggle(film) },
                onPlay = { play(film) },
                onDetails = { openDetails(film) },
                modifier = Modifier.fillMaxWidth().height(340.dp)
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            films.indices.forEach { index ->
                Box(Modifier.padding(horizontal = 3.dp)
                    .size(if (index == pager.currentPage) 8.dp else 6.dp)
                    .clip(CircleShape)
                    .background(if (index == pager.currentPage) NovaColors.primary else NovaColors.onSurface.copy(alpha = 0.3f)))
            }
        }
    }
}

@Composable
private fun SmartShelf(
    title: String,
    films: List<Film>,
    saved: Set<String>,
    progress: Map<String, PlaybackProgress>,
    toggle: (Film) -> Unit,
    openDetails: (Film) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(films.size.toString(), color = NovaColors.onSurfaceVariant, fontSize = 12.sp)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            lazyItems(films, key = { it.bookmarkId }) { film ->
                FilmCard(
                    film = film,
                    saved = film.bookmarkId in saved,
                    toggle = { toggle(film) },
                    watch = { openDetails(film) },
                    modifier = Modifier.width(216.dp),
                    progress = progress[film.bookmarkId],
                    showBadges = false
                )
            }
        }
    }
}

@Composable
internal fun Artwork(film: Film, modifier: Modifier, highQuality: Boolean = false) {
    var fallback by remember(film.bookmarkId, film.thumbnailUrl) { mutableStateOf(false) }
    val preferred = if (highQuality) film.highResThumbnailUrl else film.thumbnailUrl
    val model = if (fallback) film.thumbnailUrl else preferred
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF382065), Color(0xFF164659)))), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Movie, null, tint = Color.White.copy(alpha = .4f))
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = {
                if (!fallback && film.thumbnailUrl != preferred) fallback = true
            },
            modifier = Modifier.matchParentSize()
        )
    }
}

@Composable
private fun FeaturedCard(
    film: Film,
    eyebrow: String = "RECOMMENDED",
    saved: Boolean,
    toggle: () -> Unit,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.clip(RoundedCornerShape(22.dp))) {
        Artwork(film, Modifier.matchParentSize(), highQuality = true)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xC0060410), Color(0xFA060410))
        )))
        BookmarkButton(film, saved, toggle, Modifier.align(Alignment.TopEnd).padding(10.dp))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp)) {
            Text(eyebrow, color = Color(0xFFF784BD), fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(6.dp))
            Text(film.seriesTitle, color = Color.White, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("${film.genre}  ·  ${film.channel}", color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0D0B14))) {
                    Icon(Icons.Default.PlayArrow, null); Text("Play", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onDetails, colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                    Text("Details", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
internal fun ProviderBadge(provider: VideoProvider, modifier: Modifier = Modifier) {
    val color = when (provider) {
        VideoProvider.YOUTUBE -> Color(0xFFE53935)
        VideoProvider.VIMEO -> Color(0xFF1E88E5)
        VideoProvider.CLIFF -> Color(0xFF8E5BFF)
        VideoProvider.JY987 -> Color(0xFFF59E0B)
    }
    Text(
        provider.name,
        modifier = modifier.background(color.copy(alpha = 0.92f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        color = Color.White,
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp
    )
}

@Composable
internal fun KhmerBadge(modifier: Modifier = Modifier) {
    Text(
        "KH DUB",
        modifier = modifier.background(Color(0xFF1B5E20).copy(alpha = 0.92f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        color = Color(0xFFB9F6CA),
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp
    )
}

@Composable
internal fun BookmarkButton(film: Film, saved: Boolean, toggle: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = toggle, modifier = modifier.background(Color.Black.copy(alpha = .58f), CircleShape)) {
        Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            if (saved) "Remove ${film.title} from Saved" else "Save ${film.title}",
            tint = if (saved) NovaColors.secondary else Color.White)
    }
}

@Composable
internal fun FilmCard(
    film: Film,
    saved: Boolean,
    toggle: () -> Unit,
    watch: () -> Unit,
    modifier: Modifier,
    progress: PlaybackProgress? = null,
    showBookmark: Boolean = true,
    showBadges: Boolean = true
) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = watch)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp))) {
            Artwork(film, Modifier.matchParentSize())
            if (showBadges) {
                ProviderBadge(film.provider, Modifier.align(Alignment.TopStart).padding(6.dp))
            }
            if (showBookmark) {
                BookmarkButton(film, saved, toggle, Modifier.align(Alignment.TopEnd).padding(4.dp))
            }
            if (showBadges && film.hasPlayableKhmer) {
                KhmerBadge(Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
            progress?.let {
                LinearProgressIndicator(
                    progress = { it.fraction },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    color = NovaColors.secondary,
                    trackColor = Color.Black.copy(alpha = 0.55f)
                )
            }
        }
        Text(film.seriesTitle, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            Text(
                "${formatDuration(progress.timeMs)} / ${formatDuration(progress.durationMs)}",
                color = NovaColors.secondary,
                fontSize = 11.sp,
                maxLines = 1
            )
        } else {
            Text(film.channel, color = NovaColors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverScreen(
    feed: CatalogFeed,
    query: String,
    onQuery: (String) -> Unit,
    genre: String?,
    onGenre: (String?) -> Unit,
    shuffleSeed: Long,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    saved: Set<String>,
    toggle: (Film) -> Unit,
    watch: (Film) -> Unit
) {
    val options = remember(feed.genres) { listOf<String?>(null) + feed.genres }
    var filterProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var khmerOnly by rememberSaveable { mutableStateOf(false) }
    var typeFilter by rememberSaveable { mutableStateOf(DiscoverType.ALL.name) }
    var minScore by rememberSaveable { mutableStateOf(0.0) }
    var sortMode by rememberSaveable { mutableStateOf(DiscoverSort.RANDOM.name) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val filters = remember(filterProvider, khmerOnly, typeFilter, minScore, sortMode) {
        DiscoverFilters(
            provider = filterProvider?.let { name ->
                VideoProvider.values().firstOrNull { it.name == name }
            },
            khmerOnly = khmerOnly,
            type = DiscoverType.values().firstOrNull { it.name == typeFilter } ?: DiscoverType.ALL,
            minScore = minScore,
            sort = DiscoverSort.values().firstOrNull { it.name == sortMode } ?: DiscoverSort.RANDOM
        )
    }
    fun resetFilters() {
        filterProvider = null
        khmerOnly = false
        typeFilter = DiscoverType.ALL.name
        minScore = 0.0
        sortMode = DiscoverSort.RANDOM.name
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val resultsByGenre by produceState<Map<String?, List<Film>>?>(
        initialValue = null,
        feed.films,
        query,
        shuffleSeed,
        filters
    ) {
        value = withContext(Dispatchers.Default) {
            discoverByGenre(feed, query, shuffleSeed, filters)
        }
    }
    val episodeCounts = feed.episodeCounts
    val selectedPage = options.indexOf(genre).let { if (it >= 0) it else 0 }
    val pager = rememberPagerState(initialPage = selectedPage, pageCount = { options.size })
    val chipState = rememberLazyListState()
    LaunchedEffect(pager, options) {
        snapshotFlow { pager.currentPage to pager.isScrollInProgress }.collect { (page, scrolling) ->
            if (!scrolling) {
                val selected = options.getOrNull(page)
                if (selected != genre) onGenre(selected)
            }
        }
    }
    LaunchedEffect(genre, options) {
        val page = options.indexOf(genre).let { if (it >= 0) it else 0 }
        if (pager.currentPage != page) pager.animateScrollToPage(page)
        if (chipState.firstVisibleItemIndex != page) chipState.animateScrollToItem(page)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Discover", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Surface(
                modifier = Modifier.weight(1f).height(42.dp),
                shape = CircleShape,
                color = NovaColors.surface
            ) {
                Row(
                    Modifier.fillMaxSize().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Search, null, tint = NovaColors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("Search", color = NovaColors.onSurfaceVariant, fontSize = 14.sp, maxLines = 1)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQuery,
                            singleLine = true,
                            textStyle = TextStyle(color = NovaColors.onSurface, fontSize = 14.sp),
                            cursorBrush = SolidColor(NovaColors.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQuery("") }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Close, "Clear search", tint = NovaColors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        LazyRow(
            state = chipState,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "all") {
                GenrePill("All genres", selected = genre == null) { onGenre(null) }
            }
            lazyItems(feed.genres, key = { it }) { option ->
                GenrePill(option, selected = genre == option) { onGenre(option) }
            }
        }
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().weight(1f),
            beyondViewportPageCount = 0,
            key = { page -> options.getOrNull(page) ?: "all" }
        ) { page ->
            val pageGenre = options.getOrNull(page)
            val results = resultsByGenre?.get(pageGenre)
            if (results == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NovaColors.primary)
                }
            } else if (results.isEmpty()) {
                EmptyState("No matching films", "Clear search and filters") {
                    onQuery("")
                    onGenre(null)
                    resetFilters()
                }
            } else {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalItemSpacing = 12.dp
                    ) {
                        staggeredItems(results, key = { it.bookmarkId }) { film ->
                            val episodeCount = if (film.provider == VideoProvider.CLIFF || film.provider == VideoProvider.JY987) {
                                episodeCounts[seriesCountKey(film)] ?: 1
                            } else 1
                            DiscoverCard(
                                film,
                                film.bookmarkId in saved,
                                { toggle(film) },
                                { watch(film) },
                                episodeCount,
                                discoverAspectRatio(film)
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = NovaColors.onSurface.copy(alpha = 0.08f))
        Surface(color = NovaColors.surface) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        filters.summary() ?: "Shuffled for you",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (filters.summary() != null) "Filters applied" else "Pull to refresh for a new order",
                        fontSize = 10.sp,
                        color = NovaColors.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                if (filters.activeCount > 0) {
                    TextButton(
                        onClick = { resetFilters() },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("Reset", fontSize = 12.sp)
                    }
                }
                Button(
                    onClick = { showFilters = true },
                    modifier = Modifier.height(38.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Tune, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (filters.activeCount > 0) "Filters ${filters.activeCount}" else "Filters",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
    if (showFilters) {
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            sheetState = sheetState,
            containerColor = NovaColors.surface
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Filters", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (filters.activeCount > 0) {
                        TextButton(onClick = { resetFilters() }) { Text("Reset all") }
                    }
                }
                FilterSection("Source") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChoice("All", filterProvider == null) { filterProvider = null }
                        VideoProvider.values().forEach { provider ->
                            FilterChoice(provider.label, filterProvider == provider.name) {
                                filterProvider = provider.name
                            }
                        }
                    }
                }
                FilterSection("Type") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiscoverType.values().forEach { type ->
                            FilterChoice(type.label, typeFilter == type.name) { typeFilter = type.name }
                        }
                    }
                }
                FilterSection("Sort") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiscoverSort.values().forEach { sort ->
                            FilterChoice(sort.label, sortMode == sort.name) { sortMode = sort.name }
                        }
                    }
                }
                FilterSection("Minimum score") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0.0 to "Any", 7.0 to "7.0+", 8.0 to "8.0+", 9.0 to "9.0+").forEach { (value, label) ->
                            FilterChoice(label, minScore == value) { minScore = value }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Khmer dub only", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "Show titles with a Khmer audio track",
                            color = NovaColors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    Switch(checked = khmerOnly, onCheckedChange = { khmerOnly = it })
                }
                Button(
                    onClick = { showFilters = false },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Show results", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun FilterSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            color = NovaColors.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        content()
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) NovaColors.primary else NovaColors.primaryContainer,
        contentColor = if (selected) NovaColors.onPrimary else NovaColors.onPrimaryContainer
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun GenrePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) NovaColors.primary else NovaColors.surface,
        contentColor = if (selected) NovaColors.onPrimary else NovaColors.onSurface
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

private fun discoverAspectRatio(film: Film): Float {
    val ratios = floatArrayOf(3f / 4f, 2f / 3f, 4f / 5f, 1f, 5f / 7f)
    return ratios[Math.floorMod(film.bookmarkId.hashCode(), ratios.size)]
}

@Composable
private fun DiscoverCard(
    film: Film,
    saved: Boolean,
    toggle: () -> Unit,
    watch: () -> Unit,
    episodeCount: Int = 1,
    aspectRatio: Float = 3f / 4f
) {
    val episodic = film.provider == VideoProvider.CLIFF || film.provider == VideoProvider.JY987
    val displayTitle = if (episodic) film.seriesTitle else film.title
    Column(Modifier.fillMaxWidth().clickable(onClick = watch)) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspectRatio).clip(RoundedCornerShape(12.dp))) {
            Artwork(film, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.18f))
            )))
            BookmarkButton(film, saved, toggle, Modifier.align(Alignment.BottomEnd).padding(5.dp))
            if (episodic) {
                Text(
                    if (episodeCount > 1) "$episodeCount EP" else "1 EP",
                    modifier = Modifier.align(Alignment.TopStart).padding(7.dp)
                        .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (film.hasPlayableKhmer) KhmerBadge(Modifier.align(Alignment.BottomStart).padding(7.dp))
        }
        Text(displayTitle, Modifier.padding(start = 2.dp, end = 2.dp, top = 7.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(film.channel, Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp), color = NovaColors.onSurfaceVariant, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecommendScreen(
    feed: CatalogFeed,
    saved: Set<String>,
    toggle: (Film) -> Unit,
    openDetails: (Film) -> Unit,
    play: (Film) -> Unit
) {
    val films = feed.recommendPicksCached
    if (films.isEmpty()) {
        EmptyState("No recommendations yet", "Refresh catalog", {})
        return
    }
    val pager = rememberPagerState(pageCount = { films.size })
    VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val film = films[page]
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Artwork(film, Modifier.matchParentSize(), highQuality = true)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(
                    Color.Black.copy(alpha = 0.42f),
                    Color.Transparent,
                    Color.Black.copy(alpha = 0.38f),
                    Color.Black.copy(alpha = 0.96f)
                )
            )))
            Row(Modifier.align(Alignment.TopStart).padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FOR YOU", color = Color.White.copy(alpha = 0.82f), fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.8.sp)
                if (film.hasPlayableKhmer) KhmerBadge()
            }
            BookmarkButton(film, film.bookmarkId in saved, { toggle(film) },
                Modifier.align(Alignment.TopEnd).padding(12.dp))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (film.genre.isNotBlank()) {
                    Text(film.genre.uppercase(), color = Color(0xFFF784BD), fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(film.seriesTitle, color = Color.White, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(film.channel, color = Color.White.copy(alpha = 0.78f), fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { play(film) },
                        modifier = Modifier.height(46.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0D0B14))) {
                        Icon(Icons.Default.PlayArrow, null); Text("Play", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { openDetails(film) },
                        modifier = Modifier.height(46.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                        Text("Details", fontWeight = FontWeight.Bold)
                    }
                }
                if (page == 0) {
                    Text("Swipe up for the next recommendation", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun EmptyState(message: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(message, color = NovaColors.onSurfaceVariant)
        TextButton(onClick = onClick) { Text(action) }
    }
}



