plugins {
    alias(libs.plugins.alp)
}
dependencies {
    implementation(project(":broker"))
    implementation(libs.kotlinx.coroutines.android)
}
android {
    val apiLevel = libs.versions.android.api.get().toInt()
    namespace = "com.ohyooo.my16ada.sdk"
    compileSdk = apiLevel
    defaultConfig {
        minSdk = apiLevel
        consumerProguardFiles("broker-rules.pro")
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
