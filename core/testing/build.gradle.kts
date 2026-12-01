plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.talkora.core.testing"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api(project(":core:contracts"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
