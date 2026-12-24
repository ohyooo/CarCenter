plugins {
    alias(libs.plugins.agp)
}

android {
    namespace = "com.ohyooo.my16ada"
    val apiLevel = libs.versions.android.api.get().toInt()

    defaultConfig {
        applicationId = "com.ohyooo.my16ada"
        testInstrumentationRunner = "com.ohyooo.my16ada.preview.PreviewReviewInstrumentation"
        minSdk = apiLevel
        targetSdk = apiLevel
        versionCode = providers.gradleProperty("versionCode")
            .map(String::toInt)
            .getOrElse(1)
        versionName = "current"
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

    lint {
        disable += "ExpiredTargetSdkVersion"
    }

    buildFeatures {
        viewBinding = true
    }

    buildTypes.getByName("release").optimization.enable = true
}

dependencies {
    implementation(project(":sdk"))
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
