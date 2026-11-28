package com.example.spotifylyricsproxy.ui.cache

import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.lyrics.LrcParser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheScreen(viewModel: CacheViewModel, onBack: () -> Unit = {}) {
    val entries by viewModel.entries.collectAsState()
    val summary by viewModel.summary.collectAsState()

    val filterStatus by viewModel.filterStatus.collectAsState()
    var selectedEntry by remember { mutableStateOf<LyricCacheEntity?>(null) }

    selectedEntry?.let { entry ->
        CachedLyricsDialog(entry = entry, onDismiss = { selectedEntry = null })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cache_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.correction_back))
                    }
                }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(16.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            FilterRow(
                summary = summary,
                selectedFilter = filterStatus,
                onSelectFilter = viewModel::setFilter
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (entries.isEmpty()) {
                EmptyCacheState(filteredEmpty = summary.total > 0)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(entries, key = { it.spotifyTrackId }) { entry ->
                        val hasLyrics = !entry.syncedLyrics.isNullOrBlank() || !entry.plainLyrics.isNullOrBlank()
                        CacheEntryCard(
                            entry = entry,
                            onClick = if (hasLyrics) { { selectedEntry = entry } } else null
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterRow(
    summary: CacheSummary,
    selectedFilter: String?,
    onSelectFilter: (String?) -> Unit
) {
    val filters = listOf(
        null to "${stringResource(R.string.cache_filter_all)} ${summary.total}",
        "success" to "${stringResource(R.string.cache_filter_synced)} ${summary.success}",
        "plain_only" to "${stringResource(R.string.cache_filter_plain)} ${summary.plainOnly}",
        "not_found" to "${stringResource(R.string.cache_filter_not_found)} ${summary.notFound}",
        "failed" to "${stringResource(R.string.cache_filter_failed_fmt, summary.failed)}"
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        filters.forEach { (status, label) ->
            FilterChip(
                selected = selectedFilter == status,
                onClick = { onSelectFilter(status) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
private fun CacheEntryCard(entry: LyricCacheEntity, onClick: (() -> Unit)? = null) {
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            CacheEntryContent(entry)
        }
    } else {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            CacheEntryContent(entry)
        }
    }
}

@Composable
private fun CacheEntryContent(entry: LyricCacheEntity) {
    Row(
        modifier = Modifier.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusIcon(entry.fetchStatus)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.title.ifBlank { stringResource(R.string.generic_unknown_track) },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (entry.fetchStatus == "success" || entry.fetchStatus == "plain_only") {
                    cacheSourceLabel(entry.source)?.let { sourceLabel ->
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    RoundedCornerShape(4.dp)
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = entry.artist.ifBlank { stringResource(R.string.generic_unknown_artist) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = statusLabel(entry.fetchStatus),
            style = MaterialTheme.typography.labelMedium,
            color = statusColor(entry.fetchStatus)
        )
    }
}

@Composable
private fun CachedLyricsDialog(entry: LyricCacheEntity, onDismiss: () -> Unit) {
    val linesText = remember(entry.spotifyTrackId, entry.syncedLyrics, entry.plainLyrics) {
        val synced = entry.syncedLyrics
        if (!synced.isNullOrBlank()) {
            val parsed = LrcParser.parse(synced)
            if (parsed.isNotEmpty()) {
                parsed.joinToString("\n") { line ->
                    if (line.translation.isNullOrBlank()) line.text
                    else "${line.text}\n${line.translation}"
                }
            } else {
                synced
            }
        } else {
            entry.plainLyrics.orEmpty()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = entry.title.ifBlank { stringResource(R.string.generic_unknown_track) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.artist.ifBlank { stringResource(R.string.generic_unknown_artist) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    cacheSourceLabel(entry.source)?.let { label ->
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = linesText.ifBlank { stringResource(R.string.playback_lyrics_no_content) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.generic_ok))
            }
        }
    )
}

@Composable
private fun cacheSourceLabel(source: String): String? = when (source) {
    "" -> null
    "manual" -> stringResource(R.string.cache_source_manual)
    "lrclib" -> stringResource(R.string.lyric_source_lrclib)
    "netease" -> stringResource(R.string.lyric_source_netease)
    "qqmusic" -> stringResource(R.string.lyric_source_qqmusic)
    "kugou" -> stringResource(R.string.lyric_source_kugou)
    "amll" -> "🎵 AMLL"
    else -> source
}

@Composable
private fun StatusIcon(status: String) {
    val color = statusColor(status)
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(color.copy(alpha = 0.12f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (status == "success") Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun EmptyCacheState(filteredEmpty: Boolean = false) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(
                    if (filteredEmpty) R.string.correction_status_notfound else R.string.cache_empty_all
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (!filteredEmpty) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.cache_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun statusLabel(status: String): String =
    when (status) {
        "success" -> stringResource(R.string.cache_filter_synced)
        "plain_only" -> stringResource(R.string.cache_filter_plain)
        "not_found" -> stringResource(R.string.cache_filter_not_found)
        "failed" -> stringResource(R.string.cache_filter_failed)
        else -> status
    }

@Composable
private fun statusColor(status: String): Color =
    when (status) {
        "success" -> Color(0xFF34C759)
        "plain_only" -> Color(0xFFFF9500)
        "not_found" -> MaterialTheme.colorScheme.onSurfaceVariant
        "failed" -> Color(0xFFFF3B30)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
