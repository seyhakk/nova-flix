package com.aifilmflix.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SettingsScreen(
    feed: CatalogFeed,
    saved: Set<String>,
    history: Map<String, WatchHistoryEntry>,
    onToggleSave: (Film) -> Unit,
    onOpenDetails: (Film) -> Unit,
    onPlay: (Film) -> Unit,
    onClearHistory: () -> Unit,
    themeMode: String,
    onThemeModeChange: (String) -> Unit,
    preferKhmerAudio: Boolean,
    onPreferKhmerAudioChange: (Boolean) -> Unit,
    adsRemoved: Boolean,
    onRemoveAds: () -> Unit,
    onRestorePurchase: () -> Unit,
    refreshing: Boolean,
    refreshError: String?,
    onRefresh: () -> Unit,
    browse: () -> Unit
) {
    val savedFilms = remember(feed.films, saved) {
        saved.mapNotNull { feed.filmsById[it] ?: seedCatalog.filmsById[it] }
            .sortedBy { it.title.lowercase() }
    }
    val historyItems = remember(feed.films, history) {
        history.entries
            .sortedByDescending { it.value.updatedAt }
            .mapNotNull { (id, entry) ->
                (feed.filmsById[id] ?: seedCatalog.filmsById[id])?.let { it to entry }
            }
    }
    var showAllSaved by rememberSaveable { mutableStateOf(false) }
    var showAllHistory by rememberSaveable { mutableStateOf(false) }
    var themeDialog by rememberSaveable { mutableStateOf(false) }
    var languageDialog by rememberSaveable { mutableStateOf(false) }
    var audioDialog by rememberSaveable { mutableStateOf(false) }
    var confirmClearHistory by rememberSaveable { mutableStateOf(false) }

    val themeLabel = when (themeMode) {
        "dark" -> "Dark"
        "light" -> "Light"
        else -> "System default"
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Settings", fontWeight = FontWeight.Bold, fontSize = 28.sp)
                Text(
                    "No account needed. Bookmarks, watch history and preferences stay on this device.",
                    color = NovaColors.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }

        item {
            SectionHeader("Saved videos", savedFilms.size)
            SettingsCard {
                if (savedFilms.isEmpty()) {
                    EmptyLibraryMessage("Bookmark a film to find it here later.", "Explore films", browse)
                } else {
                    val visible = if (showAllSaved) savedFilms else savedFilms.take(3)
                    visible.forEachIndexed { index, film ->
                        if (index > 0) SettingsDivider()
                        SavedVideoRow(
                            film = film,
                            onOpen = { onOpenDetails(film) },
                            onRemove = { onToggleSave(film) }
                        )
                    }
                    if (savedFilms.size > 3) {
                        SettingsDivider()
                        TextButton(
                            onClick = { showAllSaved = !showAllSaved },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text(if (showAllSaved) "Show less" else "View all ${savedFilms.size}")
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Watch history",
                count = historyItems.size,
                action = if (historyItems.isNotEmpty()) "Clear" else null,
                onAction = { confirmClearHistory = true }
            )
            SettingsCard {
                if (historyItems.isEmpty()) {
                    EmptyLibraryMessage("Videos you start watching will appear here.", null, null)
                } else {
                    val visible = if (showAllHistory) historyItems else historyItems.take(3)
                    visible.forEachIndexed { index, (film, entry) ->
                        if (index > 0) SettingsDivider()
                        HistoryRow(film, entry) { onPlay(film) }
                    }
                    if (historyItems.size > 3) {
                        SettingsDivider()
                        TextButton(
                            onClick = { showAllHistory = !showAllHistory },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text(if (showAllHistory) "Show less" else "View all ${historyItems.size}")
                        }
                    }
                }
            }
        }

        item {
            SectionHeader("Ads & purchases")
            SettingsCard {
                SettingsRow(
                    icon = if (adsRemoved) Icons.Default.CheckCircle else Icons.Default.Block,
                    title = if (adsRemoved) "Ads removed" else "Remove ads",
                    subtitle = if (adsRemoved) "Thank you for your purchase." else "One-time purchase · hides all ads",
                    onClick = if (adsRemoved) null else onRemoveAds
                )
                SettingsDivider()
                SettingsRow(
                    icon = Icons.Default.Restore,
                    title = "Restore purchase",
                    subtitle = "Recover an existing purchase on this device",
                    onClick = onRestorePurchase
                )
            }
            Text(
                "Purchases use your Google Play account. No sign-in is required inside the app.",
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp),
                color = NovaColors.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }

        item {
            SectionHeader("Preferences")
            SettingsCard {
                SettingsRow(
                    icon = Icons.Default.DarkMode,
                    title = "Appearance",
                    subtitle = "Choose light, dark or match your device",
                    trailing = themeLabel,
                    onClick = { themeDialog = true }
                )
                SettingsDivider()
                SettingsRow(
                    icon = Icons.Default.Language,
                    title = "App language",
                    subtitle = "More translations are being prepared",
                    trailing = "English",
                    onClick = { languageDialog = true }
                )
                SettingsDivider()
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    title = "Default audio",
                    subtitle = "Used when a Khmer dub is available",
                    trailing = if (preferKhmerAudio) "Khmer dub" else "Original",
                    onClick = { audioDialog = true }
                )
            }
        }

        item {
            SectionHeader("Catalog")
            SettingsCard {
                SettingsRow(
                    icon = Icons.Default.Sync,
                    title = if (refreshing) "Refreshing catalog…" else "Refresh catalog",
                    subtitle = "${feed.films.size} titles loaded" +
                        (feed.generatedAt?.let { " · Updated $it" } ?: ""),
                    trailingView = if (refreshing) {
                        { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                    } else null,
                    onClick = if (refreshing) null else onRefresh
                )
            }
            refreshError?.let {
                Text(
                    it,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp
                )
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Nova Flix 0.3.0 (3)", color = NovaColors.onSurfaceVariant, fontSize = 12.sp)
                Text(
                    "Videos stay with their providers and are never downloaded.",
                    color = NovaColors.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
    }

    if (themeDialog) {
        ChoiceDialog(
            title = "Appearance",
            options = listOf(
                "system" to "System default",
                "light" to "Light",
                "dark" to "Dark"
            ),
            selected = themeMode,
            onSelect = {
                onThemeModeChange(it)
                themeDialog = false
            },
            onDismiss = { themeDialog = false }
        )
    }

    if (languageDialog) {
        AlertDialog(
            onDismissRequest = { languageDialog = false },
            title = { Text("App language") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = true, onClick = null)
                        Text("English", Modifier.padding(start = 8.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = false, onClick = null, enabled = false)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text("ខ្មែរ (Khmer)", color = NovaColors.onSurfaceVariant)
                            Text("Translation coming soon", color = NovaColors.onSurfaceVariant, fontSize = 11.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { languageDialog = false }) { Text("Close") } }
        )
    }

    if (audioDialog) {
        ChoiceDialog(
            title = "Default audio",
            options = listOf(
                "khmer" to "Khmer dub when available",
                "original" to "Original audio"
            ),
            selected = if (preferKhmerAudio) "khmer" else "original",
            onSelect = {
                onPreferKhmerAudioChange(it == "khmer")
                audioDialog = false
            },
            onDismiss = { audioDialog = false }
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Clear watch history?") },
            text = { Text("This removes your local watch history. Saved videos are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearHistory()
                    confirmClearHistory = false
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(value) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (count != null) {
            Text(count.toString(), color = NovaColors.onSurfaceVariant, fontSize = 12.sp)
        }
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(action, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(NovaColors.surface),
        content = content
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = NovaColors.onSurface.copy(alpha = 0.08f))
}

@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    trailing: String? = null,
    trailingView: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)?
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(NovaColors.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = NovaColors.primary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = NovaColors.onSurfaceVariant, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailingView?.invoke()
        if (trailing != null) {
            Text(trailing, color = NovaColors.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (onClick != null && trailing == null && trailingView == null) {
            Icon(Icons.Default.ChevronRight, null, tint = NovaColors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun EmptyLibraryMessage(message: String, action: String?, onClick: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(message, color = NovaColors.onSurfaceVariant, fontSize = 13.sp)
        if (action != null && onClick != null) {
            TextButton(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
private fun SavedVideoRow(film: Film, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(104.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp))) {
            Artwork(film, Modifier.matchParentSize())
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(film.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(film.channel, color = NovaColors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Bookmark, "Remove ${film.title} from Saved", tint = NovaColors.secondary)
        }
    }
}

@Composable
private fun HistoryRow(film: Film, entry: WatchHistoryEntry, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(104.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp))) {
            Artwork(film, Modifier.matchParentSize())
            if (!entry.completed && entry.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { entry.fraction },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    color = NovaColors.secondary,
                    trackColor = Color.Black.copy(alpha = 0.45f)
                )
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(film.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    entry.completed -> "Watched"
                    entry.durationMs > 0L -> "${formatDuration(entry.timeMs)} / ${formatDuration(entry.durationMs)}"
                    else -> "Recently watched"
                },
                color = if (entry.completed || entry.durationMs <= 0L) NovaColors.onSurfaceVariant else NovaColors.secondary,
                fontSize = 12.sp
            )
        }
        Icon(
            if (entry.completed) Icons.Default.Replay else Icons.Default.PlayArrow,
            contentDescription = if (entry.completed) "Watch again" else "Continue watching",
            tint = NovaColors.primary,
            modifier = Modifier.size(22.dp)
        )
    }
}
