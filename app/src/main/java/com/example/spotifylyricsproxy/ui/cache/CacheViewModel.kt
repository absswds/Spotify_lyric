package com.example.spotifylyricsproxy.ui.cache

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class CacheSummary(
    val total: Int = 0,
    val success: Int = 0,
    val plainOnly: Int = 0,
    val notFound: Int = 0,
    val failed: Int = 0,
    val bySource: Map<String, Int> = emptyMap()
)

class CacheViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)

    private val _allEntries = MutableStateFlow<List<LyricCacheEntity>>(emptyList())

    /** Currently active filter status, null = show all */
    private val _filterStatus = MutableStateFlow<String?>(null)
    val filterStatus: StateFlow<String?> = _filterStatus.asStateFlow()

    /** Currently active source filter, null = all sources */
    private val _filterSource = MutableStateFlow<String?>(null)
    val filterSource: StateFlow<String?> = _filterSource.asStateFlow()

    private val _entries = MutableStateFlow<List<LyricCacheEntity>>(emptyList())
    val entries: StateFlow<List<LyricCacheEntity>> = _entries.asStateFlow()

    private val _summary = MutableStateFlow(CacheSummary())
    val summary: StateFlow<CacheSummary> = _summary.asStateFlow()

    init {
        viewModelScope.launch {
            db.lyricCacheDao().observeAll().collect { rows ->
                _allEntries.value = rows
                _summary.value = summarizeCacheEntries(rows)
                applyFilter()
            }
        }
        // Re-filter whenever filterStatus or filterSource changes
        viewModelScope.launch {
            combine(_filterStatus, _filterSource) { status, source -> status to source }
                .collect { applyFilter() }
        }
    }

    private fun applyFilter() {
        val statusFilter = _filterStatus.value
        val sourceFilter = _filterSource.value
        val all = _allEntries.value
        _entries.value = all.filter { entry ->
            val statusOk = statusFilter == null || entry.fetchStatus == statusFilter
            val sourceOk = sourceFilter == null ||
                ((entry.fetchStatus == "success" || entry.fetchStatus == "plain_only") && entry.source == sourceFilter)
            statusOk && sourceOk
        }
    }

    fun setFilter(status: String?) {
        _filterStatus.value = status
    }

    fun setSourceFilter(source: String?) {
        _filterSource.value = source
    }
}

fun summarizeCacheEntries(entries: List<LyricCacheEntity>): CacheSummary =
    CacheSummary(
        total = entries.size,
        success = entries.count { it.fetchStatus == "success" },
        plainOnly = entries.count { it.fetchStatus == "plain_only" },
        notFound = entries.count { it.fetchStatus == "not_found" },
        failed = entries.count { it.fetchStatus == "failed" },
        bySource = entries
            .filter { (it.fetchStatus == "success" || it.fetchStatus == "plain_only") && it.source.isNotBlank() }
            .groupingBy { it.source }
            .eachCount()
    )
