import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Cloud or local Supabase. The publishable key is safe to ship; never put a secret key here.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.talkora.app"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        applicationId = "com.talkora.com"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 95
        versionName = "2.11.0"
        buildConfigField("String", "SUPABASE_URL", "\"${localProperties.getProperty("talkora.supabaseUrl", "")}\"")
        for ((name, key) in listOf("APP_ID" to "fcmAppId", "API_KEY" to "fcmApiKey", "PROJECT" to "fcmProject", "SENDER" to "fcmSender")) {
            buildConfigField("String", "FCM_$name", "\"${localProperties.getProperty("talkora.$key", "")}\"")
        }
        buildConfigField("String", "SUPABASE_KEY", "\"${localProperties.getProperty("talkora.supabaseKey", "")}\"")
        // The relay-media Worker (cloudflare/relay-media). Blank turns it off: files then go through media-link.
        buildConfigField("String", "MEDIA_URL", "\"${localProperties.getProperty("talkora.mediaUrl", "https://relay-media.nischalpandey-dev.workers.dev")}\"")
        // KLIPY wants each phone to ask it directly, so its key is in the app. Without one, GIFs say they are not set up.
        buildConfigField("String", "KLIPY_KEY", "\"${localProperties.getProperty("talkora.klipyKey", "")}\"")
        // Google AdMob IDs come strictly from local.properties for release builds (never fall back to test units in release).
        val admobAppIdProp = localProperties.getProperty("talkora.admobAppId")?.trim().orEmpty()
        val releaseHasRealAdmob = admobAppIdProp.isNotBlank() && !admobAppIdProp.contains("3940256099942544")
        manifestPlaceholders["admobAppId"] = admobAppIdProp.ifBlank { "ca-app-pub-3940256099942544~3347511713" }
        buildConfigField("boolean", "ADMOB_ENABLED_IN_BUILD", releaseHasRealAdmob.toString())
        buildConfigField("String", "ADMOB_REWARDED_VERIFIED_ID", "\"${localProperties.getProperty("talkora.admobRewardedVerifiedId")?.trim().orEmpty()}\"")
        buildConfigField("String", "ADMOB_REWARDED_AI_ID", "\"${localProperties.getProperty("talkora.admobRewardedAiId")?.trim().orEmpty()}\"")
        buildConfigField("String", "ADMOB_NATIVE_STORIES_ID", "\"${localProperties.getProperty("talkora.admobNativeStoriesId")?.trim().orEmpty()}\"")
        buildConfigField("String", "ADMOB_NATIVE_CHANNELS_ID", "\"${localProperties.getProperty("talkora.admobNativeChannelsId")?.trim().orEmpty()}\"")
    }
    // The signing key lives outside the project. Losing it means nobody can update the app.
    val signing = Properties().apply {
        file(System.getProperty("user.home") + "/.talkora/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        getByName("debug") {
            // Debug builds always use Google's official test ad IDs so testing never triggers invalid traffic.
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("boolean", "ADMOB_ENABLED_IN_BUILD", "true")
            buildConfigField("String", "ADMOB_REWARDED_VERIFIED_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "ADMOB_REWARDED_AI_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "ADMOB_NATIVE_STORIES_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
            buildConfigField("String", "ADMOB_NATIVE_CHANNELS_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
        }
        getByName("release") {
            signingConfig = signingConfigs.findByName("release")
            // R8 shrinks and optimises the code: without it Compose runs unoptimised and every screen lags.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Phones only (see splits below). Emulators use the debug build.
        }
        // Runs the UI on in-memory sample data. Installs beside the real app; has no backend.
        create("uiPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            matchingFallbacks += "debug"
        }
    }
    // One APK per kind of phone for releases: each carries only its own copy of the encryption library (about 14 MB).
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }
    packaging {
        jniLibs {
            // Signal's test build is not needed in the app.
            excludes += "**/libsignal_jni_testing.so"
            // Compressed in the APK: a much smaller download, unpacked once when installed.
            useLegacyPackaging = true
        }
        resources {
            // Signal's library also carries its code for Mac, Windows and Linux computers; a phone never uses it.
            excludes += listOf("/*.dylib", "/*.dll", "**/*.dylib", "**/*.dll")
        }
    }
    compileOptions {
        // Signal's library uses newer Java APIs; this backports them to older Android versions.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The real backend: every build type except uiPreview.
    sourceSets {
        getByName("debug").kotlin.directories += "src/live/kotlin"
        getByName("release").kotlin.directories += "src/live/kotlin"
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":ui"))
    implementation(project(":core:contracts"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.play.services.ads)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    debugImplementation(project(":core:data"))
    releaseImplementation(project(":core:data"))
    debugImplementation(project(":core:calling"))
    releaseImplementation(project(":core:calling"))
    debugImplementation(project(":core:notifications"))
    releaseImplementation(project(":core:notifications"))
    "uiPreviewImplementation"(project(":core:testing"))
}
