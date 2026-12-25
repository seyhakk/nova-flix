package com.aifilmflix.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun FilmDetailScreen(
    film: Film,
    catalog: CatalogFeed,
    saved: Boolean,
    progress: PlaybackProgress?,
    history: Map<String, WatchHistoryEntry>,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onPlayFilm: (Film) -> Unit,
    onToggleSave: () -> Unit,
    onSelectFilm: (Film) -> Unit,
    onBrowseGenre: (String) -> Unit
) {
    val context = LocalContext.current
    val episodes = remember(catalog.films, film.bookmarkId) { cliffEpisodes(catalog, film) }
    val isSeries = episodes.size > 1
    val resumeEpisode = remember(episodes, history) { seriesResumeEpisode(episodes, history) }
    val watchedCount = remember(episodes, history) {
        episodes.count { history[it.bookmarkId]?.completed == true }
    }
    val resumeOther = if (isSeries) resumeEpisode?.takeIf { it.bookmarkId != film.bookmarkId } else null
    val similar by produceState(
        initialValue = emptyList<Film>(),
        catalog.films,
        film.bookmarkId
    ) {
        value = withContext(Dispatchers.Default) { similarFilms(catalog, film) }
    }
    BackHandler(onBack = onBack)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Box(Modifier.fillMaxWidth().height(340.dp)) {
                Artwork(film, Modifier.matchParentSize(), highQuality = true)
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.55f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.35f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
                )
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { shareFilm(context, film) }) {
                        Icon(Icons.Default.Share, "Share", tint = Color.White)
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderBadge(film.provider)
                        if (film.hasPlayableKhmer) KhmerBadge()
                        film.episodeLabel?.let { label ->
                            Text(
                                label,
                                modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (isSeries) film.seriesTitle else film.title,
                        color = Color.White,
                        fontSize = 30.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(film.channel, color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp, maxLines = 1)
                        film.score?.takeIf { it > 0.0 }?.let { score ->
                            Text(
                                "★ ${String.format(Locale.US, "%.1f", score)}",
                                color = Color(0xFFFFD54F),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        film.views?.takeIf { it > 0L }?.let { views ->
                            Text("${formatCount(views)} views", color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
                        }
                    }
                    if (isSeries) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${episodes.size} episodes · $watchedCount watched" +
                                (film.episodeLabel?.let { " · viewing $it" } ?: ""),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                progress?.let { savedProgress ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { savedProgress.fraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = NovaColors.secondary,
                            trackColor = Color.White.copy(alpha = 0.15f)
                        )
                        val remaining = (savedProgress.durationMs - savedProgress.timeMs).coerceAtLeast(0L)
                        Text(
                            "${formatDuration(remaining)} left",
                            color = NovaColors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { if (resumeOther != null) onPlayFilm(resumeOther) else onPlay() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF0D0B14)
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                resumeOther != null -> "Continue ${resumeOther.episodeLabel ?: "series"}"
                                progress != null -> "Continue watching"
                                else -> "Watch now"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Visible,
                            softWrap = false
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleSave,
                        modifier = Modifier.height(48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (saved) "Saved" else "Save", maxLines = 1, softWrap = false)
                    }
                }
                Text(
                    film.description?.takeIf { it.isNotBlank() }
                        ?: "No description available for this title yet. Watch on ${film.provider.label} for the full episode.",
                    color = NovaColors.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                if (film.genres.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        film.genres.forEach { genre ->
                            SuggestionChip(onClick = { onBrowseGenre(genre) }, label = { Text(genre) })
                        }
                    }
                }
            }
        }

        if (episodes.size > 1) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Episodes · ${episodes.size}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "$watchedCount watched · ${episodes.size - watchedCount} remaining",
                            color = NovaColors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    if (resumeEpisode != null) {
                        TextButton(onClick = { onPlayFilm(resumeEpisode) }) {
                            Text(
                                "Resume ${resumeEpisode.episodeLabel ?: "series"}",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            items(episodes, key = { it.bookmarkId }) { episode ->
                EpisodeRow(
                    episode = episode,
                    selected = episode.bookmarkId == film.bookmarkId,
                    entry = history[episode.bookmarkId],
                    onSelect = { onSelectFilm(episode) },
                    onPlay = { onPlayFilm(episode) }
                )
            }
        }

        if (similar.isNotEmpty()) {
            item {
                Text(
                    "More like this",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(similar, key = { it.bookmarkId }) { suggestion ->
                        FilmCard(
                            film = suggestion,
                            saved = false,
                            toggle = {},
                            watch = { onSelectFilm(suggestion) },
                            modifier = Modifier.width(216.dp),
                            showBookmark = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Film,
    selected: Boolean,
    entry: WatchHistoryEntry?,
    onSelect: () -> Unit,
    onPlay: () -> Unit
) {
    Surface(
        onClick = onSelect,
        modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) NovaColors.primaryContainer else NovaColors.surface
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(124.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp))) {
                Artwork(episode, Modifier.matchParentSize())
                if (episode.hasPlayableKhmer) {
                    KhmerBadge(Modifier.align(Alignment.BottomStart).padding(4.dp))
                }
                if (entry != null && !entry.completed && entry.timeMs > 0L && entry.durationMs > 0L) {
                    LinearProgressIndicator(
                        progress = { entry.fraction },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                        color = NovaColors.secondary,
                        trackColor = Color.Black.copy(alpha = 0.45f)
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        episode.episodeLabel ?: "Episode",
                        color = if (selected) NovaColors.primary else NovaColors.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    if (entry?.completed == true) {
                        Text(
                            "Watched",
                            color = NovaColors.onSurfaceVariant,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (entry != null && entry.timeMs > 0L && entry.durationMs > 0L) {
                        Text(
                            "${formatDuration(entry.timeMs)} / ${formatDuration(entry.durationMs)}",
                            color = NovaColors.secondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Text(
                    episode.episodeDisplayTitle,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onPlay) {
                Icon(
                    Icons.Default.PlayArrow,
                    "Play ${episode.episodeDisplayTitle}",
                    tint = if (selected) NovaColors.primary else NovaColors.onSurface
                )
            }
        }
    }
}
