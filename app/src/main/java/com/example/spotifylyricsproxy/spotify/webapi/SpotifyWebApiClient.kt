package com.example.spotifylyricsproxy.spotify.webapi

import com.example.spotifylyricsproxy.util.sharedHttpClient
import com.example.spotifylyricsproxy.BuildConfig
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object SpotifyWebApiClient {

    private const val BASE_URL = "https://api.spotify.com/"

    val httpClient: OkHttpClient by lazy {
        sharedHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                if (BuildConfig.DEBUG) {
                    android.util.Log.i("SpotifyApi", "${request.method} ${request.url.encodedPath}")
                }
                val response = chain.proceed(request)
                if (BuildConfig.DEBUG) {
                    if (response.code in 200..299) {
                        android.util.Log.i("SpotifyApi", "→ ${response.code}")
                    } else {
                        val body = runCatching { response.peekBody(2048).string() }.getOrDefault("")
                        android.util.Log.i("SpotifyApi", "→ ${response.code} body=$body")
                    }
                }
                response
            }
            .build()
    }

    private val retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(httpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val api: SpotifyWebApi by lazy {
        retrofit.create(SpotifyWebApi::class.java)
    }

    fun authHeader(accessToken: String) = "Bearer $accessToken"
}
