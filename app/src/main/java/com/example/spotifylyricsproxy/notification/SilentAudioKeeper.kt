package com.example.spotifylyricsproxy.notification

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/**
 * Plays silence whenever playback is active (both locally on Spotify and on another Connect
 * device). ColorOS "Hans" tracks active audio streams per UID and freezes background apps without
 * one within seconds even when battery optimization is unrestricted, stalling the media card
 * lyrics; an app with an active audio stream is kept running. No audio focus is requested, so
 * Spotify and other apps are not interrupted.
 */
class SilentAudioKeeper {
    private var track: AudioTrack? = null

    fun start() {
        val existing = track
        if (existing != null) {
            if (existing.playState == AudioTrack.PLAYSTATE_PLAYING) return
            stop()
        }
        val rate = 8_000
        val samples = rate // one second of 16-bit mono silence, looped
        var built: AudioTrack? = null
        val started = runCatching {
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples * 2)
                .build()
            built = audioTrack
            val written = audioTrack.write(ShortArray(samples), 0, samples)
            if (written < 0) error("AudioTrack.write failed: $written")
            val loopRes = audioTrack.setLoopPoints(0, samples, -1)
            if (loopRes != AudioTrack.SUCCESS) error("AudioTrack.setLoopPoints failed: $loopRes")
            audioTrack.play()
            if (audioTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                error("AudioTrack did not enter PLAYING state: ${audioTrack.playState}")
            }
            audioTrack
        }.onFailure {
            Log.w(TAG, "Silent track failed", it)
            built?.let { t ->
                runCatching { t.stop() }
                runCatching { t.release() }
            }
        }.getOrNull()
        track = started
        Log.i(TAG, "Silent keep-alive started: ${started != null}")
    }

    fun stop() {
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        runCatching { t.release() }
        Log.i(TAG, "Silent keep-alive stopped")
    }

    private companion object {
        const val TAG = "SilentAudioKeeper"
    }
}
