package com.example.spotifylyricsproxy.spotify.remote

import com.example.spotifylyricsproxy.spotify.webapi.SpotifyDevice
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyPlayerState
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectDeviceFollowerTest {
    private val phone = device("phone-id", "Pixel 8", "Smartphone")
    private val speaker = device("speaker-id", "Kitchen", "Speaker")

    private class FakeHost : ConnectDeviceFollower.Host {
        override var track = SpotifyTrackInfo(trackId = "local", isPaused = true)
        var refreshes = 0
        override fun refreshLocal() { refreshes++ }
        override fun showPaused(positionMs: Long?) { track = track.copy(isPaused = true) }
        override fun showRemote(track: SpotifyTrackInfo, shuffling: Boolean, repeatMode: Int, artUrl: String?) {
            this.track = track
        }
    }

    private val host = FakeHost()
    private var answer: PlayerAnswer? = PlayerAnswer(null)
    private var follow = true
    private var online = true
    private val follower = ConnectDeviceFollower(
        CoroutineScope(Dispatchers.Unconfined), host, DeviceMatcher(setOf("pixel 8")) { false },
        fetchPlayer = { answer }, followEnabled = { follow }, canPoll = { online }
    )

    private fun device(id: String, name: String, type: String) = SpotifyDevice(_id = id, _name = name, _type = type)

    private fun playing(on: SpotifyDevice, trackId: String) = PlayerAnswer(
        SpotifyPlayerState(isPlaying = true, progressMs = 5_000, item = SpotifyTrack(_id = trackId, _name = "Song"), device = on)
    )

    @Test
    fun `another device's track is followed until it stops`() = runBlocking {
        answer = playing(speaker, "remote")
        assertEquals(5_000L, follower.step())
        assertTrue(follower.otherDevicePlaying)
        assertEquals("remote", host.track.trackId)

        answer = PlayerAnswer(null)
        follower.step()
        assertFalse(follower.otherDevicePlaying)
        assertEquals(1, host.refreshes)
    }

    @Test
    fun `a failed request changes nothing`() = runBlocking {
        answer = playing(speaker, "remote")
        follower.step()
        answer = null
        follower.step()
        assertTrue(follower.otherDevicePlaying)
        assertEquals("remote", host.track.trackId)
    }

    @Test
    fun `playback that is not followed shows paused`() = runBlocking {
        follow = false
        host.track = host.track.copy(isPaused = false)
        answer = playing(speaker, "remote")
        follower.step()
        assertTrue(follower.playingElsewhere)
        assertFalse(follower.otherDevicePlaying)
        assertEquals("local", host.track.trackId)
        assertTrue(host.track.isPaused)

        answer = playing(phone, "local")
        follower.step()
        assertFalse(follower.playingElsewhere)
        assertEquals(1, host.refreshes)
    }

    @Test
    fun `without the Web API the phone's own events count again`() = runBlocking {
        answer = playing(speaker, "remote")
        follower.step()
        online = false
        follower.step()
        assertFalse(follower.otherDevicePlaying)
        assertEquals(1, host.refreshes)
    }

    @Test
    fun `this phone is recognised and a track change in flight is left undecided`() {
        val matcher = DeviceMatcher(setOf("pixel 8")) { false }
        val local = SpotifyTrackInfo(trackId = "a", isPaused = false)
        val renamed = device("own", "My phone", "Smartphone")
        // Same kind of device but another track: could be a change in flight.
        assertNull(matcher.isThisDevice(renamed, "b", local, false))
        assertEquals(true, matcher.isThisDevice(renamed, "a", local, false))
        // Learned the id: later track mismatches no longer matter.
        assertEquals(true, matcher.isThisDevice(renamed, "b", local, false))
        assertEquals(false, matcher.isThisDevice(speaker, "a", local, false))
    }
}
