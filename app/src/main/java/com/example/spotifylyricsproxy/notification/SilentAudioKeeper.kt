package com.example.spotifylyricsproxy.notification

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/**
 * Plays an inaudible stream whenever playback is active (both locally on Spotify and on another
 * Connect device). ColorOS "Hans" tracks active audio streams per UID and freezes background apps
 * without one within seconds even when battery optimization is unrestricted, stalling the media
 * card lyrics; an app with an active audio stream is kept running. No audio focus is requested,
 * so Spotify and other apps are not interrupted.
 *
 * Hans still freezes an app whose stream it counts as silence ("ignore sys_silence audio"). A
 * static all-zero 8 kHz track was flagged that way: AudioFlinger reported "playing mute data",
 * and its audio analysis column (Meta in `dumpsys media.audio_flinger`) stayed 0 while Spotify's
 * streaming float track showed 1. So this streams float noise the way a player does.
 */
class SilentAudioKeeper {
    @Volatile private var track: AudioTrack? = null
    private var writer: Thread? = null

    fun start() {
        val existing = track
        if (existing != null) {
            if (existing.playState == AudioTrack.PLAYSTATE_PLAYING) return
            stop()
        }
        var built: AudioTrack? = null
        val started = runCatching {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val minBytes = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBytes, RATE / 5 * 2 * 4))
                .build()
            built = audioTrack
            audioTrack.play()
            if (audioTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                error("AudioTrack did not enter PLAYING state: ${audioTrack.playState}")
            }
            audioTrack
        }.onFailure {
            Log.w(TAG, "Keep-alive track failed", it)
            built?.let { t ->
                runCatching { t.stop() }
                runCatching { t.release() }
            }
        }.getOrNull()
        track = started
        if (started != null) {
            writer = Thread({ writeLoop(started) }, "SilentAudioKeeper").apply {
                isDaemon = true
                start()
            }
        }
        Log.i(TAG, "Silent keep-alive started: ${started != null}")
    }

    /** Blocking writes pace themselves to the playback rate, so this loop costs almost nothing. */
    private fun writeLoop(t: AudioTrack) {
        // A 24 kHz tone (the sign flips every frame), above human hearing. Hans still counted
        // -80 dBFS noise as silence, so the level has to be real.
        val chunk = FloatArray(RATE / 10 * 2) { i -> if ((i / 2) % 2 == 0) LEVEL else -LEVEL }
        while (track === t) {
            val written = runCatching { t.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
            if (written < 0) break
        }
    }

    fun stop() {
        val t = track ?: return
        track = null
        runCatching { t.pause() }
        runCatching { t.flush() }
        writer?.join(500)
        writer = null
        runCatching { t.stop() }
        runCatching { t.release() }
        Log.i(TAG, "Silent keep-alive stopped")
    }

    private companion object {
        const val TAG = "SilentAudioKeeper"
        const val RATE = 48_000
        const val LEVEL = 1e-3f // -60 dBFS
    }
}
