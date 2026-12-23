buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.agp) apply false
    alias(libs.plugins.alp) apply false
}

allprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions {
            freeCompilerArgs.addAll(
                listOf(
                    "-Xconsistent-data-class-copy-visibility",
                    "-Xexplicit-api=strict",
                    "-Xbackend-threads=4",
                    "-jvm-target=25",
                    "-Xreturn-value-checker=full",
                )
            )
        }
    }
}
