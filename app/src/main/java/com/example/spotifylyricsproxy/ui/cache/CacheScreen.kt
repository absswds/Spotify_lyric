package com.example.spotifylyricsproxy.ui.cache

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.lyrics.LrcParser
import com.example.spotifylyricsproxy.ui.common.AppTopBar
import com.example.spotifylyricsproxy.ui.common.SourceBadge
import com.example.spotifylyricsproxy.ui.common.StatusBadge
import com.example.spotifylyricsproxy.ui.common.lyricCacheStatusColor
import com.example.spotifylyricsproxy.ui.common.sourceDisplayLabel
import com.example.spotifylyricsproxy.ui.theme.ExpressiveShapes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheScreen(viewModel: CacheViewModel, onBack: () -> Unit = {}) {
    val entries by viewModel.entries.collectAsState()
    val summary by viewModel.summary.collectAsState()
    val filterStatus by viewModel.filterStatus.collectAsState()
    val filterSource by viewModel.filterSource.collectAsState()
    var selectedEntry by remember { mutableStateOf<LyricCacheEntity?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    selectedEntry?.let { entry ->
        CachedLyricsSheet(entry = entry, onDismiss = { selectedEntry = null })
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.cache_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior
            )
        },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            FilterRow(
                summary = summary,
                selectedFilter = filterStatus,
                onSelectFilter = viewModel::setFilter
            )
            if (summary.bySource.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                SourceFilterRow(
                    bySource = summary.bySource,
                    selectedSource = filterSource,
                    onSelectSource = viewModel::setSourceFilter
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (entries.isEmpty()) {
                EmptyCacheState(filteredEmpty = summary.total > 0)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
        "failed" to "${stringResource(R.string.cache_filter_failed_fmt, summary.failed)}"
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        filters.forEach { (status, label) ->
            val selected = selectedFilter == status
            FilterChip(
                selected = selected,
                onClick = { onSelectFilter(status) },
                label = { Text(label) },
                leadingIcon = if (selected) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null
            )
        }
    }
}

private val SOURCE_ORDER = listOf("amll", "netease", "qqmusic", "kugou", "lrclib", "manual")

@Composable
private fun SourceFilterRow(
    bySource: Map<String, Int>,
    selectedSource: String?,
    onSelectSource: (String?) -> Unit
) {
    val ordered = remember(bySource) {
        val known = SOURCE_ORDER.filter { it in bySource }
        val extra = (bySource.keys - SOURCE_ORDER.toSet()).sorted()
        known + extra
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val allSelected = selectedSource == null
        FilterChip(
            selected = allSelected,
            onClick = { onSelectSource(null) },
            label = { Text(stringResource(R.string.cache_filter_source_all)) },
            leadingIcon = if (allSelected) {
                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
            } else null
        )
        ordered.forEach { src ->
            val selected = selectedSource == src
            val label = sourceDisplayLabel(src) ?: src
            val count = bySource[src] ?: 0
            FilterChip(
                selected = selected,
                onClick = { onSelectSource(src) },
                label = { Text("$label $count") },
                leadingIcon = if (selected) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null
            )
        }
    }
}

@Composable
private fun CacheEntryCard(entry: LyricCacheEntity, onClick: (() -> Unit)? = null) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = colors
        ) {
            CacheEntryContent(entry)
        }
    } else {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = colors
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
                    if (entry.source.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        SourceBadge(source = entry.source)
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
        StatusBadge(status = entry.fetchStatus)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CachedLyricsSheet(entry: LyricCacheEntity, onDismiss: () -> Unit) {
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = entry.title.ifBlank { stringResource(R.string.generic_unknown_track) },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.artist.ifBlank { stringResource(R.string.generic_unknown_artist) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (entry.source.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    SourceBadge(source = entry.source)
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = linesText.ifBlank { stringResource(R.string.playback_lyrics_no_content) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun StatusIcon(status: String) {
    val color = lyricCacheStatusColor(status)
    val icon = when (status) {
        "success" -> Icons.Rounded.CheckCircle
        "plain_only" -> Icons.Rounded.WarningAmber
        "failed" -> Icons.Rounded.ErrorOutline
        else -> Icons.Rounded.SearchOff
    }
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(color.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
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
        shape = ExpressiveShapes.LargeIncreased,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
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
