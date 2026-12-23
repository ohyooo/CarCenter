plugins {
    alias(libs.plugins.alp)
}
dependencies {
    implementation(libs.kotlinx.coroutines.android)
}
android {
    val apiLevel = libs.versions.android.api.get().toInt()
    namespace = "com.ohyooo.broker"
    compileSdk = apiLevel
    defaultConfig {
        minSdk = apiLevel
        consumerProguardFiles("consumer-rules.pro")
    }
    compileSdk {
        version = release(libs.versions.compile.sdk.get().toInt()) {
            minorApiLevel = libs.versions.compile.minor.get().toInt()
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }
}
