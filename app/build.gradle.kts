import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing: CI passes these as environment variables (see RELEASING.md);
// locally they can live in keystore.properties, which is gitignored.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(key)

// Version: version.txt at the repo root (bumping it on main publishes a release, see RELEASING.md).
// CI can override it with MB_VERSION_NAME (tag pushes and manual runs).
val versionNameValue = System.getenv("MB_VERSION_NAME")?.takeIf { it.isNotBlank() }
    ?: rootProject.file("version.txt").readText().trim()
val versionCodeValue = versionNameValue.split(".", "-").take(3)
    .map { it.toIntOrNull() ?: 0 }
    .let { (it + listOf(0, 0, 0)).take(3) }
    .let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

android {
    namespace = "app.materialbox.music"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "app.materialbox.music"
        // Android 12+: dynamic color.
        minSdk = 31
        targetSdk = 36
        versionCode = versionCodeValue
        versionName = versionNameValue
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("MB_KEYSTORE_PATH")
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = signingValue("MB_KEYSTORE_PASSWORD")
                keyAlias = signingValue("MB_KEY_ALIAS")
                keyPassword = signingValue("MB_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val release = signingConfigs.getByName("release")
            signingConfig = if (release.storeFile != null) release else signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Everything that isn't about Android itself is shared with the Windows app (../desktop).
    sourceSets["main"].kotlin.directories.add("../shared/src/main/kotlin")
    // Code all three of my apps use, from MaterialBox's repository (materialbox/common/README.md).
    for (part in listOf("core", "sync", "updates", "ui", "glass", "android", "family", "car")) sourceSets["main"].kotlin.directories.add("../materialbox/common/$part")
    sourceSets["test"].kotlin.directories.add("../shared/src/test/kotlin")
    sourceSets["test"].resources.directories.add("../shared/src/test/resources")

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric's graphics and media3's stand-in decoders crash when they share a process.
        unitTests.all { it.forkEvery = 1; it.maxParallelForks = 2 }
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.inspector)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    // Passkeys, through Android's own prompt.
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.glass)
    implementation(libs.haze.blur.materials)
    implementation(libs.material.color.utilities)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    // Only its stand-in decoders are used, not the libraries media3 tests itself with.
    testImplementation(libs.media3.test.robolectric) {
        exclude(group = "org.mockito"); exclude(group = "com.google.truth"); exclude(group = "com.google.truth.extensions"); exclude(group = "com.squareup.okhttp3")
        exclude(module = "kotlinx-coroutines-guava"); exclude(module = "kotlin-reflect")
    }
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
