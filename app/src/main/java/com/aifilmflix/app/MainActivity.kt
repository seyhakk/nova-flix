package com.aifilmflix.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import java.time.LocalDate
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

private enum class Tab { Home, Discover, Saved, Profile }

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
                            Tab.Discover -> DiscoverScreen(feed, query, { query = it }, genre, { genre = it }, saved, ::toggle, ::openDetails)
                            Tab.Saved -> SavedScreen(feed, saved, ::toggle, ::openDetails) { browse(null) }
                            Tab.Profile -> ProfileScreen(
                                feed, refreshing, refreshError, ::refreshCatalog,
                                { openLink(context, "https://aifilmflix.com/") }
                            )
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
                Tab.Discover -> Icons.Default.Explore
                Tab.Saved -> Icons.Default.BookmarkBorder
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
    var date by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        date = LocalDate.now()
        onPauseOrDispose { }
    }
    val featured = feed.featured
    val pick = dailyPick(feed, date)
    val continueRow = continueWatching(feed, progress)
    val khmerRow = filmsWithKhmer(feed)
    val cliffRow = cliffSeriesPicks(feed)
    val jy987Row = jy987SeriesPicks(feed)
    val ratedRow = topRated(feed)
    val viewedRow = mostViewed(feed)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.nova_mark), null, Modifier.size(40.dp))
                Spacer(Modifier.width(6.dp))
                Text("NOVA", fontWeight = FontWeight.Black, fontSize = 21.sp, letterSpacing = 1.sp)
                Text("FLIX", color = NovaColors.secondary, fontWeight = FontWeight.Black, fontSize = 21.sp, letterSpacing = 1.sp)
                Spacer(Modifier.weight(1f))
                Text("${feed.films.size} titles", color = NovaColors.onSurfaceVariant, fontSize = 12.sp)
                IconButton(onClick = { browse(null) }) { Icon(Icons.Default.Search, "Search films") }
            }
        }
        if (featured != null) {
            item {
                FeaturedCard(
                    film = featured,
                    saved = featured.bookmarkId in saved,
                    toggle = { toggle(featured) },
                    onPlay = { play(featured) },
                    onDetails = { openDetails(featured) }
                )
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
        if (khmerRow.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "Khmer dubbed",
                    films = khmerRow,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        if (cliffRow.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "CLIFF series",
                    films = cliffRow,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        if (jy987Row.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "JY987 series",
                    films = jy987Row,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        if (ratedRow.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "Top rated",
                    films = ratedRow,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        if (viewedRow.isNotEmpty()) {
            item {
                SmartShelf(
                    title = "Most watched",
                    films = viewedRow,
                    saved = saved,
                    progress = progress,
                    toggle = toggle,
                    openDetails = openDetails
                )
            }
        }
        item {
            Text("Browse by genre", Modifier.padding(start = 20.dp, top = 8.dp), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lazyItems(feed.genres) { genre -> SuggestionChip(onClick = { browse(genre) }, label = { Text(genre) }) }
            }
        }
        item {
            Surface(onClick = { openDetails(pick) }, modifier = Modifier.padding(horizontal = 20.dp), shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(pick, Modifier.width(96.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("TODAY’S PICK", color = NovaColors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Text(pick.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Default.PlayArrow, null)
                }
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
internal fun Artwork(film: Film, modifier: Modifier) {
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF382065), Color(0xFF164659)))), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Movie, null, tint = Color.White.copy(alpha = .4f))
        AsyncImage(model = film.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun FeaturedCard(film: Film, saved: Boolean, toggle: () -> Unit, onPlay: () -> Unit, onDetails: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 260.dp).clip(RoundedCornerShape(22.dp))) {
        Artwork(film, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF3060410)))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("FEATURED", color = NovaColors.secondary, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.5.sp)
                ProviderBadge(film.provider)
                if (film.khmer != null) KhmerBadge()
            }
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
                Spacer(Modifier.weight(1f))
                BookmarkButton(film, saved, toggle)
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
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = watch)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp))) {
            Artwork(film, Modifier.matchParentSize())
            ProviderBadge(film.provider, Modifier.align(Alignment.TopStart).padding(6.dp))
            if (showBookmark) {
                BookmarkButton(film, saved, toggle, Modifier.align(Alignment.TopEnd).padding(4.dp))
            }
            if (film.khmer != null) {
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
            Text(film.genre, color = NovaColors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DiscoverScreen(feed: CatalogFeed, query: String, onQuery: (String) -> Unit, genre: String?, onGenre: (String?) -> Unit,
                           saved: Set<String>, toggle: (Film) -> Unit, watch: (Film) -> Unit) {
    val results = discover(feed, query, genre)
    Column(Modifier.fillMaxSize().imePadding()) {
        Text("Discover", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = query, onValueChange = onQuery, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(16.dp),
            leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text("Title, channel or genre") },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, "Clear search") } })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = genre == null, onClick = { onGenre(null) }, label = { Text("All") })
            feed.genres.forEach { option ->
                FilterChip(selected = option == genre, onClick = { onGenre(option) }, label = { Text(option) })
            }
        }
        if (results.isEmpty()) {
            EmptyState("No matching films", "Clear search and filters") { onQuery(""); onGenre(null) }
        } else {
            Text(if (results.size == 1) "1 film" else "${results.size} films", Modifier.padding(start = 20.dp), color = NovaColors.onSurfaceVariant)
            key(query, genre, feed.films.size) { FilmGrid(results, saved, toggle, watch) }
        }
    }
}

@Composable
private fun SavedScreen(feed: CatalogFeed, saved: Set<String>, toggle: (Film) -> Unit, watch: (Film) -> Unit, browse: () -> Unit) {
    val bookmarks = feed.films.filter { it.bookmarkId in saved }
    Column(Modifier.fillMaxSize()) {
        Text("Saved films", Modifier.padding(start = 20.dp, top = 16.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (bookmarks.isEmpty()) EmptyState("Bookmark a film to find it here later.", "Explore films", browse)
        else FilmGrid(bookmarks, saved, toggle, watch)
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
private fun FilmGrid(results: List<Film>, saved: Set<String>, toggle: (Film) -> Unit, watch: (Film) -> Unit) {
    LazyVerticalGrid(columns = GridCells.Adaptive(144.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        gridItems(results, key = { it.bookmarkId }) { film ->
            FilmCard(film, film.bookmarkId in saved, { toggle(film) }, { watch(film) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ProfileScreen(
    feed: CatalogFeed,
    refreshing: Boolean,
    refreshError: String?,
    onRefresh: () -> Unit,
    openCatalog: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Profile", fontWeight = FontWeight.Bold, fontSize = 28.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.AccountCircle, null, Modifier.size(44.dp), tint = NovaColors.primary)
            Text("Guest viewer", Modifier.padding(start = 12.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Text("Saved films are bookmarks on this device. Saving a film doesn’t download the video.", color = NovaColors.onSurfaceVariant)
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
        Text("The app refreshes public catalog metadata, titles, thumbnails and official provider links. Videos stay with YouTube, Vimeo, CLIFF and JY987 and are never downloaded.", color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
        OutlinedButton(onClick = openCatalog) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp)); Text("Visit AI Film Flix")
        }
    }
}
