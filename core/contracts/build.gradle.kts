plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.talkora.core.contracts"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.coroutines.core)
    // Phone numbers: country codes, checking a number, and turning contacts into +977... form.
    api(libs.libphonenumber)
    implementation(libs.androidx.core.ktx)
}
