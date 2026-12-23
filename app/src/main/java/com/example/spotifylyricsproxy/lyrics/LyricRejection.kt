package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity
import java.security.MessageDigest

/**
 * What "mark as wrong" blocks. A lyric is recognised two ways:
 * - by its text and timing ([fingerprint]): works for cached rows, which carry no provider
 *   id, and for providers without a numeric one (AMLL);
 * - by `source:id` ([idKey]): still matches when the provider edits the text slightly.
 */
object LyricRejection {

    private const val FINGERPRINT_PREFIX = "fp:"

    /** Null when there is no text to recognise. */
    fun fingerprint(lines: List<LrcLine>): String? {
        val text = lines.filter { it.text.isNotBlank() }
            .joinToString("\n") { "${it.startMs}|${it.text.trim()}" }
        if (text.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return FINGERPRINT_PREFIX + digest.joinToString("") { "%02x".format(it) }
    }

    fun fingerprint(syncedLyrics: String?): String? =
        syncedLyrics?.takeIf { it.isNotBlank() }?.let { fingerprint(LrcParser.parse(it)) }

    /** Null for id 0, which means "the provider gave no usable id". */
    fun idKey(source: String, id: Long): String? = if (id == 0L) null else "$source:$id"

    /** The keys that stand for this candidate. */
    fun keysOf(candidate: LyricCandidate): List<String> =
        listOfNotNull(idKey(candidate.source, candidate.id), fingerprint(candidate.syncedLyrics))

    /** Keys of stored rows. Rows from older versions hold the bare provider id. */
    fun keys(rows: List<RejectedLyricMatchEntity>): Set<String> = rows.mapTo(HashSet()) {
        if (':' in it.sourceLyricId) it.sourceLyricId else "${it.source}:${it.sourceLyricId}"
    }

    fun isRejected(candidate: LyricCandidate, rejected: Set<String>): Boolean {
        if (rejected.isEmpty()) return false
        // "source:0" can only come from an old row; honour it for candidates without an id.
        return "${candidate.source}:${candidate.id}" in rejected ||
            fingerprint(candidate.syncedLyrics)?.let { it in rejected } == true
    }
}
