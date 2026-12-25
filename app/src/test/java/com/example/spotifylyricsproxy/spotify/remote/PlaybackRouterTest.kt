package com.example.spotifylyricsproxy.spotify.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRouterTest {
    private val sent = mutableListOf<String>()

    private inner class Fake(private val name: String, override var available: Boolean = true) : PlaybackModeSource {
        override fun play() { sent += "$name play" }
        override fun pause() { sent += "$name pause" }
        override fun skipNext() { sent += "$name next" }
        override fun skipPrevious() { sent += "$name previous" }
        override fun seekTo(positionMs: Long) { sent += "$name seek" }
        override fun setShuffle(shuffling: Boolean, onFailed: () -> Unit) { sent += "$name shuffle" }
        override fun setRepeat(repeatMode: Int, onFailed: () -> Unit) { sent += "$name repeat" }
    }

    private val remote = Fake("remote")
    private val session = Fake("session")
    private val web = Fake("web")
    private var elsewhere = false
    private val router = PlaybackRouter(remote, session, web) { elsewhere }

    private fun all() {
        router.play(); router.skipNext(); router.skipPrevious(); router.pause(); router.seekTo(1)
        router.setShuffle(true) {}; router.setRepeat(RepeatMode.OFF) {}
    }

    @Test
    fun `play and skips wake Spotify through the media session, the rest use App Remote`() {
        all()
        assertEquals(
            listOf("session play", "session next", "session previous", "remote pause", "remote seek", "remote shuffle", "remote repeat"),
            sent
        )
    }

    @Test
    fun `everything goes to the Web API while another device plays`() {
        elsewhere = true
        all()
        assertEquals(7, sent.size)
        assertEquals(true, sent.all { it.startsWith("web ") })
    }

    @Test
    fun `each source stands in when the other is missing`() {
        session.available = false
        router.play()
        session.available = true
        remote.available = false
        router.pause()
        assertEquals(listOf("remote play", "session pause"), sent)
    }
}
