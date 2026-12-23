package com.example.spotifylyricsproxy.ui.playback

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.ui.common.AppTopBar
import com.example.spotifylyricsproxy.ui.common.Haptics
import com.example.spotifylyricsproxy.ui.common.SourceBadge
import com.example.spotifylyricsproxy.ui.theme.AppTheme
import com.example.spotifylyricsproxy.ui.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsCorrectionScreen(
    viewModel: PlaybackViewModel,
    onBack: () -> Unit
) {
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val currentLine by viewModel.currentLyricLine.collectAsStateWithLifecycle()
    val parsedLyrics by viewModel.parsedLyrics.collectAsStateWithLifecycle()
    val lyricStatus by viewModel.lyricStatus.collectAsStateWithLifecycle()
    val allCandidates by viewModel.candidates.collectAsStateWithLifecycle()
    // Too weak to be the song: not worth offering.
    val candidates = remember(allCandidates) { allCandidates.filter { it.score >= MIN_SHOWN_SCORE } }
    val currentOffsetMs by viewModel.currentOffsetMs.collectAsStateWithLifecycle()
    val showCandidatePicker by viewModel.showCandidatePicker.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    // Auto-search when entering the correction screen if no lyrics are loaded.
    LaunchedEffect(Unit) {
        if (parsedLyrics.isEmpty() && lyricStatus !is com.example.spotifylyricsproxy.lyrics.LyricStatus.Searching) {
            viewModel.reSearchLyrics()
        } else {
            // Lyrics came from the cache or an earlier search: still list every provider's
            // version so another one can be picked, without replacing what is showing.
            viewModel.loadCandidatesIfNeeded()
        }
    }

    if (showCandidatePicker && candidates.isNotEmpty()) {
        val selectedIndex = remember { mutableStateOf(-1) }
        ModalBottomSheet(
            onDismissRequest = viewModel::dismissCandidatePicker,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = stringResource(R.string.correction_candidate_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(candidates.size) { index ->
                        val c = candidates[index]
                        val isSelected = selectedIndex.value == index
                        Surface(
                            onClick = { selectedIndex.value = if (isSelected) -1 else index },
                            shape = MaterialTheme.shapes.large,
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            ListItem(
                                headlineContent = {
                                    Text(
                                        text = stringResource(R.string.correction_candidate_format, index + 1, c.trackName),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                supportingContent = {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = stringResource(R.string.correction_candidate_subtitle, c.artistName, matchLabel(c.score)),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        SourceBadge(source = c.source)
                                    }
                                },
                                trailingContent = {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { selectedIndex.value = if (isSelected) -1 else index }
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
                ) {
                    TextButton(onClick = viewModel::dismissCandidatePicker) {
                        Text(stringResource(R.string.generic_cancel))
                    }
                    Button(
                        onClick = {
                            val picked = candidates.getOrNull(selectedIndex.value)
                            val index = picked?.let { allCandidates.indexOf(it) } ?: -1
                            if (index >= 0) {
                                viewModel.selectCandidate(index)
                            }
                        },
                        enabled = selectedIndex.value >= 0
                    ) {
                        Text(stringResource(R.string.generic_ok))
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.correction_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior
            )
        },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Current song section
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = currentTrack.title.ifEmpty { stringResource(R.string.correction_no_track) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = currentTrack.artist.ifEmpty { "" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    val lineText = currentLine?.text ?: stringResource(R.string.correction_status_no_lyrics)
                    Text(
                        text = stringResource(R.string.correction_current_line_label, lineText),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (currentLine != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (currentLine != null) {
                        Text(
                            text = stringResource(R.string.correction_line_count_format, parsedLyrics.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    lyricStatus?.let { status ->
                        Text(
                            text = statusLabel(status),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Offset controls
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.correction_offset_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (currentOffsetMs != 0L) {
                                Text(
                                    text = "${stringResource(R.string.correction_current_offset_label)}: ${currentOffsetMs}ms",
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = AppTheme.extendedColors.warning
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.correction_no_offset),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (currentOffsetMs != 0L) {
                            TextButton(onClick = viewModel::resetOffset) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.correction_reset_offset))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.correction_advance_short),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.correction_delay_short),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OffsetChip("-0.5s", Modifier.weight(1f)) { viewModel.adjustOffset(-500) }
                        OffsetChip("-0.2s", Modifier.weight(1f)) { viewModel.adjustOffset(-200) }
                        OffsetChip("-0.1s", Modifier.weight(1f)) { viewModel.adjustOffset(-100) }
                        Spacer(modifier = Modifier.width(2.dp))
                        OffsetChip("+0.1s", Modifier.weight(1f)) { viewModel.adjustOffset(100) }
                        OffsetChip("+0.2s", Modifier.weight(1f)) { viewModel.adjustOffset(200) }
                        OffsetChip("+0.5s", Modifier.weight(1f)) { viewModel.adjustOffset(500) }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action buttons
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.correction_actions_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = viewModel::reSearchLyrics,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.correction_research))
                    }

                    if (candidates.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = viewModel::showCandidateSelection,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.correction_view_candidates, candidates.size))
                        }
                    }

                    if (lyricStatus is com.example.spotifylyricsproxy.lyrics.LyricStatus.Synced) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = viewModel::rejectCurrentMatch,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
                        ) {
                            Text(stringResource(R.string.correction_mark_wrong))
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun OffsetChip(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val view = LocalView.current
    Surface(
        onClick = {
            Haptics.tick(view)
            onClick()
        },
        modifier = modifier.height(38.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun statusLabel(status: com.example.spotifylyricsproxy.lyrics.LyricStatus): String = when (status) {
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.Idle -> stringResource(R.string.playback_title_waiting)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.Searching -> stringResource(R.string.correction_status_searching)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.Synced -> stringResource(R.string.correction_status_synced, matchLabel(status.score))
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.PlainOnly -> stringResource(R.string.correction_status_plain)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.NotFound -> stringResource(R.string.correction_status_notfound)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.LowConfidence -> stringResource(R.string.correction_status_low, matchLabel(status.score))
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.ParseError -> stringResource(R.string.correction_status_parse_error)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.Error -> stringResource(R.string.correction_status_error, status.message)
    is com.example.spotifylyricsproxy.lyrics.LyricStatus.MobileDataRestricted -> stringResource(R.string.correction_status_mobile_restricted)
}

/**
 * Below the automatic acceptance bar (50) on purpose: a version titled in its original
 * language (a Korean title for Spotify's English one) scores in the 30s yet is the song.
 * Only the user can tell, so offer it, labelled as uncertain.
 */
private const val MIN_SHOWN_SCORE = 30

/** Words instead of a raw score. */
@Composable
private fun matchLabel(score: Int): String = stringResource(
    when {
        score >= 85 -> R.string.match_very_close
        score >= 65 -> R.string.match_close
        score >= 50 -> R.string.match_possible
        else -> R.string.match_weak
    }
)
