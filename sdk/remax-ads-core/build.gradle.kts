plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.remax.ads"
    compileSdk { version = release(37) }
    defaultConfig {
        minSdk = 26
        buildConfigField("String", "REMAX_VERSION", "\"1.0.0-alpha01\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.kotlinx.coroutines.android)
}
