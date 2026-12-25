rootProject.name = "mb-music-desktop"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
    // The same list of versions as the phone app's.
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
