buildscript {
    dependencies {
        // The Android plugin brings its own, older Kotlin; use the one the Compose compiler matches.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
