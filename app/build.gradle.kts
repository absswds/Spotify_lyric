import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) load(file.inputStream())
}
val spotifyClientId: String = localProperties.getProperty("spotify.client.id") ?: "MISSING_CLIENT_ID"

android {
    namespace = "com.example.spotifylyricsproxy"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.spotifylyricsproxy"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "2.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ML Kit's native translation libraries are ~15 MB per ABI; x86 is emulator-only.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")

        manifestPlaceholders.putAll(mapOf(
            "redirectSchemeName" to "spotifylyricsproxy",
            "redirectHostName" to "callback"
        ))
    }

    // Release key from local.properties (never committed). Without it (e.g. CI) the release
    // build stays unsigned.
    val releaseStore = localProperties.getProperty("release.store.file")
    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = rootProject.file(releaseStore)
            storePassword = localProperties.getProperty("release.store.password")
            keyAlias = localProperties.getProperty("release.key.alias")
            keyPassword = localProperties.getProperty("release.key.password")
        }
    }

    buildTypes {
        release {
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Room writes the schema of each database version here; commit it, migrations are written against it.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation(libs.spotify.auth)
    implementation(libs.gson)
    implementation(libs.coil.compose)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.androidx.media)
    implementation(libs.work.runtime)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.langid)
    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.icu4j)
    androidTestImplementation(libs.androidx.junit.ext)
    androidTestImplementation(libs.androidx.espresso.core)
}

// LocaleStringsTest reads the strings.xml files directly: rerun it when they change.
tasks.withType<Test>().configureEach {
    inputs.dir("src/main/res").withPathSensitivity(PathSensitivity.RELATIVE)
    listOf("lyricsEval.input", "lyricsEval.out", "lyricsEval.limit", "lyricsEval.mode").forEach { key ->
        project.findProperty(key)?.let { systemProperty(key, it.toString()) }
    }
    if (project.findProperty("lyricsEval.input") != null) {
        outputs.upToDateWhen { false }
    }
}
