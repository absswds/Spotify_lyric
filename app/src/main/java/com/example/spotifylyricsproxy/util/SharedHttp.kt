package com.example.spotifylyricsproxy.util

import okhttp3.OkHttpClient

/**
 * Base for every client in the app: build with `sharedHttpClient.newBuilder()` so they
 * share one connection pool and thread pool while keeping their own timeouts.
 */
val sharedHttpClient: OkHttpClient by lazy { OkHttpClient() }
