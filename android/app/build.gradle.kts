plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// A release is signed with your own key if these are set (see README.md), else with the debug key.
val keystore: String? = System.getenv("OPENBLOCKER_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "org.openblocker.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "org.openblocker.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("OPENBLOCKER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("OPENBLOCKER_KEY_ALIAS")
                keyPassword = System.getenv("OPENBLOCKER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        localeFilters += listOf("en", "de")
        generateLocaleConfig = true
    }

    // android.util.Log does nothing in unit tests, instead of throwing.
    testOptions.unitTests.isReturnDefaultValues = true

    lint {
        warningsAsErrors = true
        abortOnError = true
        // New versions of libraries shouldn't break the build on their own.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }

    dependenciesInfo {
        // An encrypted list of dependencies that only Google can read; not needed outside its store.
        includeInApk = false
        includeInBundle = false
    }
}

/** The built-in categories and unlock texts are the desktop app's, so there is one list to maintain. */
abstract class CopyShared : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val shared: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun copy() {
        for (file in shared) file.copyTo(assets.file(file.name).get().asFile, overwrite = true)
    }
}

val copyShared = tasks.register<CopyShared>("copyShared") {
    val core = rootProject.layout.projectDirectory.dir("../src-tauri/core")
    shared.from(core.file("catalog.json"), core.file("texts.json"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyShared, CopyShared::assets)
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit)
    testImplementation(libs.json) // Android's own org.json is only a stub in unit tests
}
