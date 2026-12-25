package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import com.example.spotifylyricsproxy.ui.theme.SpotifyLyricProxyTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import com.example.spotifylyricsproxy.ui.common.MaterialSwitch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spotifylyricsproxy.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricDisplaySettingsSheet(
    onDismiss: () -> Unit
) {
    // Alignment and blur live in the player menu's quick tiles; only what has no
    // other home is here.
    val currentDim by LyricDisplayPreferences.dimLevel

    SpotifyLyricProxyTheme(forceDark = true) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            scrimColor = Color.Black.copy(alpha = 0.18f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.lyric_settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.lyric_settings_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val currentSp = LyricDisplayPreferences.fontSizeCurrent.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_font_size, "${currentSp.toInt()}sp"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = currentSp,
                        onValueChange = { LyricDisplayPreferences.setFontSizeCurrent(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setFontSizeCurrent(LyricDisplayPreferences.fontSizeCurrent.value, persist = true) },
                        valueRange = 12f..36f,
                        steps = 23
                    )
                }

                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_dim_level),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val dimLabels = listOf(
                        "low" to stringResource(R.string.lyric_settings_dim_low),
                        "medium" to stringResource(R.string.lyric_settings_dim_medium),
                        "high" to stringResource(R.string.lyric_settings_dim_high)
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        dimLabels.forEachIndexed { index, (value, label) ->
                            SegmentedButton(
                                selected = currentDim == value,
                                onClick = { LyricDisplayPreferences.setDimLevel(value) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = dimLabels.size),
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }

                val lineGap = LyricDisplayPreferences.lineSpacing.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_line_spacing, "${lineGap.toInt()}dp"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = lineGap,
                        onValueChange = { LyricDisplayPreferences.setLineSpacing(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setLineSpacing(LyricDisplayPreferences.lineSpacing.value, persist = true) },
                        valueRange = 0f..30f,
                        steps = 14
                    )
                }

                val coverScale = LyricDisplayPreferences.coverScale.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_cover_size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = coverScale,
                        onValueChange = { LyricDisplayPreferences.setCoverScale(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setCoverScale(LyricDisplayPreferences.coverScale.value, persist = true) },
                        valueRange = 0f..1f
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.lyric_settings_show_next_up),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    MaterialSwitch(
                        checked = LyricDisplayPreferences.showNextUp.value,
                        onCheckedChange = LyricDisplayPreferences::setShowNextUp
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(onClick = onDismiss) {
                        Text(stringResource(R.string.lyric_settings_done))
                    }
                }
            }
        }
    }
}
