package com.aifilmflix.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val NovaColors = darkColorScheme(
    background = Color(0xFF0D0B14), surface = Color(0xFF17131F),
    primary = Color(0xFFC1A5FF), onPrimary = Color(0xFF280C52), secondary = Color(0xFFF784BD),
    onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFFBCB5C9)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent { MaterialTheme(colorScheme = NovaColors) { NovaFlixApp() } }
    }
}

private enum class Tab { Home, Recommend, Discover, Profile }

@Composable
private fun NovaFlixApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nova_flix", Context.MODE_PRIVATE) }
    val repository = remember { CatalogRepository(context) }
    val original = remember { prefs.getStringSet("watchlist", emptySet()).orEmpty().toSet() }
    var saved by remember { mutableStateOf(migrateBookmarks(original)) }
    var feed by remember { mutableStateOf(seedCatalog) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(prefs) {
        if (saved != original) prefs.edit().putStringSet("watchlist", saved).apply()
    }
    LaunchedEffect(Unit) {
        val cached = withContext(kotlinx.coroutines.Dispatchers.IO) { repository.cached() }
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
    }
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var playingId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(decodePlaybackProgress(prefs.getString("playback_progress", null))) }
    val screens = rememberSaveableStateHolder()
    val selected = feed.films.find { it.bookmarkId == selectedId }
        ?: seedCatalog.films.find { it.bookmarkId == selectedId }
    val playing = feed.films.find { it.bookmarkId == playingId }
        ?: seedCatalog.films.find { it.bookmarkId == playingId }

    fun toggle(film: Film) {
        saved = toggleBookmark(saved, film)
        prefs.edit().putStringSet("watchlist", saved).apply()
    }
    fun openDetails(film: Film) { selectedId = film.bookmarkId }
    fun play(film: Film) {
        selectedId = film.bookmarkId
        playingId = film.bookmarkId
    }
    fun saveProgress(film: Film, timeMs: Long, durationMs: Long) {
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

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (playing != null) {
            BackHandler { playingId = null }
            FilmPlayerScreen(
                film = playing,
                onBack = { playingId = null },
                startPositionMs = progress[playing.bookmarkId]?.timeMs ?: 0L,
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
                            Tab.Home -> HomeScreen(feed, saved, progress, ::toggle, ::openDetails, ::play, ::browse)
                            Tab.Recommend -> RecommendScreen(feed, saved, ::toggle, ::openDetails, ::play)
                            Tab.Discover -> DiscoverScreen(feed, query, { query = it }, genre, { genre = it }, saved, ::toggle, ::openDetails)
                            Tab.Profile -> ProfileScreen(
                                feed, saved, ::toggle, ::openDetails,
                                refreshing, refreshError, ::refreshCatalog
                            ) { browse(null) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppNavigation(tab: Tab, onSelect: (Tab) -> Unit) {
    NavigationBar(containerColor = Color(0xFF13101C)) {
        Tab.entries.forEach { item ->
            val icon = when (item) {
                Tab.Home -> Icons.Default.Home
                Tab.Recommend -> Icons.Default.PlayCircle
                Tab.Discover -> Icons.Default.Explore
                Tab.Profile -> Icons.Default.AccountCircle
            }
            NavigationBarItem(selected = item == tab, onClick = { onSelect(item) },
                icon = { Icon(icon, null) }, label = { Text(item.name) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = NovaColors.primary,
                    selectedTextColor = NovaColors.primary, indicatorColor = Color(0xFF33234C)))
        }
    }
}

@Composable
private fun HomeScreen(
    feed: CatalogFeed,
    saved: Set<String>,
    progress: Map<String, PlaybackProgress>,
    toggle: (Film) -> Unit,
    openDetails: (Film) -> Unit,
    play: (Film) -> Unit,
    browse: (String?) -> Unit
) {
    val slideshow = remember(feed.films) { slideshowPicks(feed) }
    val continueRow = continueWatching(feed, progress)
    val ratedRow = remember(feed.films) { topRated(feed, 20) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)) {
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
                RecommendationSlideshow(slideshow, saved, toggle, play, openDetails)
            }
        }
        if (continueRow.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "Continue watching",
                    films = continueRow,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        if (ratedRow.isNotEmpty()) {
            item {
                SmartShelf("Top picks", ratedRow, saved, progress, toggle, openDetails)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Browse by genre", Modifier.padding(horizontal = 20.dp), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lazyItems(feed.genres) { genre -> SuggestionChip(onClick = { browse(genre) }, label = { Text(genre) }) }
                }
            }
        }
    }
}

@Composable
private fun RecommendationSlideshow(
    films: List<Film>,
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
                    .background(if (index == pager.currentPage) NovaColors.primary else Color.White.copy(alpha = 0.3f)))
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
                    progress = progress[film.bookmarkId]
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("RECOMMENDED", color = NovaColors.secondary, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.5.sp)
                ProviderBadge(film.provider)
                if (film.hasPlayableKhmer) KhmerBadge()
            }
            Spacer(Modifier.height(6.dp))
            Text(film.title, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("${film.genre}  ·  ${film.channel}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = NovaColors.background)) {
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
    showBookmark: Boolean = true
) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = watch)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp))) {
            Artwork(film, Modifier.matchParentSize())
            ProviderBadge(film.provider, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (showBookmark) {
                BookmarkButton(film, saved, toggle, Modifier.align(Alignment.TopEnd).padding(4.dp))
            }
            if (film.hasPlayableKhmer) {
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
        Text(film.title, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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

@Composable
private fun DiscoverScreen(feed: CatalogFeed, query: String, onQuery: (String) -> Unit, genre: String?, onGenre: (String?) -> Unit,
                           saved: Set<String>, toggle: (Film) -> Unit, watch: (Film) -> Unit) {
    val options = remember(feed.genres) { listOf<String?>(null) + feed.genres }
    val resultsByGenre = remember(feed.films, feed.genres, query) { discoverByGenre(feed, query) }
    val episodeCounts = remember(feed.films) { seriesEpisodeCounts(feed) }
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
                            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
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
            val results = resultsByGenre[pageGenre].orEmpty()
            if (results.isEmpty()) {
                EmptyState("No matching films", "Clear search and filters") { onQuery(""); onGenre(null) }
            } else {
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
}

@Composable
private fun GenrePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) Color.White else NovaColors.surface,
        contentColor = if (selected) NovaColors.background else Color.White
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
    val films = remember(feed.films) { feed.films.shuffled().take(200) }
    if (films.isEmpty()) {
        EmptyState("No recommendations yet", "Refresh catalog", {})
        return
    }
    val pager = rememberPagerState(pageCount = { films.size })
    VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val film = films[page]
        val active = pager.currentPage == page && !pager.isScrollInProgress
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Artwork(film, Modifier.matchParentSize(), highQuality = true)
            if (active) {
                MutedAutoplayPreview(film, Modifier.matchParentSize())
            }
            Box(
                Modifier.matchParentSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { openDetails(film) }
            )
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
                    Text(film.genre.uppercase(), color = NovaColors.secondary, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(film.title, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(film.channel, color = Color.White.copy(alpha = 0.78f), fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { play(film) },
                        modifier = Modifier.height(46.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = NovaColors.background)) {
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

@Composable
private fun ProfileScreen(
    feed: CatalogFeed,
    saved: Set<String>,
    toggle: (Film) -> Unit,
    openDetails: (Film) -> Unit,
    refreshing: Boolean,
    refreshError: String?,
    onRefresh: () -> Unit,
    browse: () -> Unit
) {
    val bookmarks = remember(feed.films, saved) { feed.films.filter { it.bookmarkId in saved } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Profile", fontWeight = FontWeight.Bold, fontSize = 28.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AccountCircle, null, Modifier.size(44.dp), tint = NovaColors.primary)
                    Text("Guest viewer", Modifier.padding(start = 12.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                Text("Saved films are bookmarks on this device. Saving a film doesn’t download the video.", color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Saved films", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${bookmarks.size}", color = NovaColors.onSurfaceVariant, fontSize = 12.sp)
            }
        }
        if (bookmarks.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Bookmark a film to find it here later.", color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
                    TextButton(onClick = browse) { Text("Explore films") }
                }
            }
        } else {
            lazyItems(bookmarks, key = { it.bookmarkId }) { film ->
                SavedRow(film, { openDetails(film) }, { toggle(film) })
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider()
                Text("Catalog", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${feed.films.size} titles loaded" + (feed.generatedAt?.let { " · Updated $it" } ?: ""),
                    color = NovaColors.onSurfaceVariant,
                    fontSize = 13.sp
                )
                Button(onClick = onRefresh, enabled = !refreshing, modifier = Modifier.fillMaxWidth()) {
                    if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (refreshing) "Refreshing catalog…" else "Refresh catalog")
                }
                refreshError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                Text("The app refreshes public catalog metadata, titles, thumbnails and official provider links. Videos stay with YouTube, Vimeo and the series providers and are never downloaded.", color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SavedRow(film: Film, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NovaColors.surface)
            .clickable(onClick = onOpen).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(116.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp))) {
            Artwork(film, Modifier.matchParentSize())
            ProviderBadge(film.provider, Modifier.align(Alignment.TopStart).padding(4.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(film.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(film.channel, color = NovaColors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Bookmark, "Remove ${film.title} from Saved", tint = NovaColors.secondary)
        }
    }
}
