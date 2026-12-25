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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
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
import java.util.Locale

@Composable
internal fun FilmDetailScreen(
    film: Film,
    catalog: CatalogFeed,
    saved: Boolean,
    progress: PlaybackProgress?,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onPlayFilm: (Film) -> Unit,
    onToggleSave: () -> Unit,
    onSelectFilm: (Film) -> Unit,
    onBrowseGenre: (String) -> Unit
) {
    val context = LocalContext.current
    val episodes = remember(catalog, film.bookmarkId) { cliffEpisodes(catalog, film) }
    val similar = remember(catalog, film.bookmarkId) { similarFilms(catalog, film) }
    BackHandler(onBack = onBack)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Box(Modifier.fillMaxWidth().height(340.dp)) {
                Artwork(film, Modifier.matchParentSize())
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.55f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.25f),
                                NovaColors.background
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
                        if (film.khmer != null) KhmerBadge()
                        film.episodeLabel?.let { label ->
                            Text(
                                label,
                                modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        film.title,
                        fontSize = 30.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(film.channel, color = NovaColors.onSurfaceVariant, fontSize = 13.sp, maxLines = 1)
                        film.score?.takeIf { it > 0.0 }?.let { score ->
                            Text(
                                "★ ${String.format(Locale.US, "%.1f", score)}",
                                color = Color(0xFFFFD54F),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        film.views?.takeIf { it > 0L }?.let { views ->
                            Text("${formatCount(views)} views", color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
                        }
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
                        onClick = onPlay,
                        modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = NovaColors.background
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (progress != null) "Continue watching" else "Watch now", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onToggleSave, modifier = Modifier.height(48.dp)) {
                        Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (saved) "Saved" else "Save")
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
                OutlinedButton(onClick = { openLink(context, film.sourceUrl) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open in ${film.provider.label}")
                }
            }
        }

        if (episodes.size > 1) {
            item {
                Text(
                    "Episodes · ${episodes.size}",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            items(episodes, key = { it.bookmarkId }) { episode ->
                EpisodeRow(
                    episode = episode,
                    selected = episode.bookmarkId == film.bookmarkId,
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
    onSelect: () -> Unit,
    onPlay: () -> Unit
) {
    Surface(
        onClick = onSelect,
        modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) Color(0xFF2A2140) else NovaColors.surface
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(124.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp))) {
                Artwork(episode, Modifier.matchParentSize())
                if (episode.khmer != null) {
                    KhmerBadge(Modifier.align(Alignment.BottomStart).padding(4.dp))
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    episode.episodeLabel ?: "Episode",
                    color = if (selected) NovaColors.primary else NovaColors.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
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
                    tint = if (selected) NovaColors.primary else Color.White
                )
            }
        }
    }
}
