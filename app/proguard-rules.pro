# Gson / Retrofit read these classes by reflection: keep their field names.
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
# Keep new API response models in one of these packages.
-keep class com.example.spotifylyricsproxy.spotify.webapi.** { *; }
-keep class com.example.spotifylyricsproxy.lyrics.lrclib.** { *; }
-keep class com.example.spotifylyricsproxy.lyrics.netease.** { *; }

# Spotify SDKs
-keep class com.spotify.** { *; }
-dontwarn com.spotify.**
