package com.example.spotifylyricsproxy.spotify.remote

import android.util.Log
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyDevice

/** Decides whether the Connect device the Web API reports is this phone. */
class DeviceMatcher(
    /** Names Spotify may list this device under (the system device name, or the model). */
    private val localNames: Set<String>,
    private val isTablet: () -> Boolean
) {
    /**
     * This phone's Spotify Connect device id, learned the first time a poll is sure the
     * playback is here. Spotify's device name often matches neither the system name nor the
     * model, so without it every check falls back to comparing tracks.
     */
    @Volatile private var ownDeviceId: String = ""

    private val names = localNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /**
     * Null while unsure: right after a track change the Web API and App Remote briefly report
     * different tracks. Deciding "elsewhere" then latched the other-device state, after which
     * the phone's own events were ignored and the player stayed on the old track.
     */
    fun isThisDevice(
        device: SpotifyDevice?,
        itemId: String?,
        local: SpotifyTrackInfo,
        otherDevicePlaying: Boolean
    ): Boolean? {
        if (device == null) return false
        if (ownDeviceId.isNotEmpty() && device.id.isNotEmpty()) return device.id == ownDeviceId
        val ownType = if (isTablet()) "Tablet" else "Smartphone"
        val here = when {
            device.name.trim().lowercase() in names -> true
            !device.type.equals(ownType, ignoreCase = true) -> false
            local.isPaused || otherDevicePlaying || itemId == null -> false
            local.trackId == itemId -> true
            else -> null
        }
        if (here == true && device.id.isNotEmpty()) {
            ownDeviceId = device.id
            Log.i("DeviceMatcher", "This device is Spotify device ${device.id} ('${device.name}')")
        }
        return here
    }
}
