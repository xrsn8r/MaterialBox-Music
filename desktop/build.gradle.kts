import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// MB Music for Windows: the phone app's shared code in a window of its own, with mpv as the player.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.desktop)
}

// The same version as the phone app (CI sets MB_VERSION from version.txt).
val appVersion = (System.getenv("MB_VERSION") ?: rootDir.resolve("../version.txt").readText()).trim()
version = appVersion

kotlin {
    jvmToolchain(21)
    sourceSets.main { kotlin.srcDir("../shared/src/main/kotlin") }
    // Code all three of my apps use, from MaterialBox's repository (materialbox/common/README.md).
    sourceSets.main { for (part in listOf("core", "sync", "updates", "ui", "glass", "desktop")) kotlin.srcDir("../materialbox/common/$part") }
    sourceSets.test { kotlin.srcDir("../shared/src/test/kotlin") }
}
sourceSets.test { resources.srcDir("../shared/src/test/resources") }

/** The icon library cut down to the icons named in the app's compiled code. */
val allIcons by configurations.creating { isTransitive = false }
val usedIcons by tasks.registering {
    val classes = sourceSets.main.get().output.classesDirs
    val icons: FileCollection = allIcons
    val out = layout.buildDirectory.file("icons/icons.jar")
    inputs.files(classes, icons)
    outputs.file(out)
    doLast {
        val name = Regex("androidx/compose/material/icons/[a-z/]+/[A-Za-z0-9_]+Kt")
        val used = classes.asFileTree.filter { it.extension == "class" }
            .flatMap { f -> name.findAll(f.readText(Charsets.ISO_8859_1)).map { it.value + ".class" } }.toSortedSet()
        ZipOutputStream(out.get().asFile.outputStream()).use { zip ->
            val (extended, core) = icons.partition { "extended" in it.name }.let { (e, c) -> ZipFile(e.single()) to ZipFile(c.single()) }
            used.filter { core.getEntry(it) == null }.forEach { path ->
                val entry = extended.getEntry(path) ?: error("No icon $path in the icon library")
                zip.putNextEntry(ZipEntry(path))
                extended.getInputStream(entry).use { it.copyTo(zip) }
                zip.closeEntry()
            }
            extended.close(); core.close()
        }
    }
}

dependencies {
    allIcons(libs.desktop.icons.core)
    allIcons(libs.desktop.icons.extended)
    implementation(compose.desktop.currentOs)
    // Named here because the Compose plugin's own alias is for a much older Material.
    implementation(libs.desktop.material3)
    // The full icon set is 38 MB. The app is compiled against it, but only ships the icons it uses.
    implementation(libs.desktop.icons.core)
    compileOnly(libs.desktop.icons.extended)
    runtimeOnly(files(usedIcons))
    implementation(libs.desktop.navigation.compose)
    implementation(libs.desktop.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.coil.network.okhttp)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.blur.materials)
    implementation(libs.material.color.utilities)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(compose.desktop.uiTestJUnit4)
}

tasks.test {
    useJUnit()
    // Where to put pictures of the screens, when they're wanted.
    listOf("MB_SHOTS", "DISPLAY").forEach { k -> System.getenv(k)?.let { environment(k, it) } }
    // Drawing whole pages takes a while without a graphics card.
    systemProperty("kotlinx.coroutines.test.default_timeout", "3m")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

val generateBuildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildinfo")
    val version = appVersion
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/materialbox/music/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.materialbox.music\n\nobject BuildInfo {\n    const val VERSION = \"$version\"\n}\n")
    }
}
kotlin.sourceSets.main { kotlin.srcDir(generateBuildInfo) }
// The heading font, shared with the phone app.
tasks.processResources { from("../app/src/main/res/font") { into("font") } }

compose.desktop {
    application {
        mainClass = "app.materialbox.music.MainKt"
        jvmArgs("-Xmx768m")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "MB Music"
            packageVersion = appVersion.substringBefore('-') // MSI versions are plain numbers
            description = "Plays the music in your TorBox"
            vendor = "MaterialBox"
            // mpv is unpacked into app-resources/windows/mpv by CI and ships inside the installer.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("app-resources"))
            modules("jdk.httpserver", "jdk.unsupported", "java.naming", "jdk.crypto.ec")
            windows {
                menuGroup = "MaterialBox"
                shortcut = true
                perUserInstall = true
                dirChooser = false
                // Must never change: it's how Windows knows a new installer upgrades the old one.
                upgradeUuid = "c879c795-5ab3-4767-97f1-80d3e8730e52"
                iconFile.set(project.layout.projectDirectory.file("icon.ico"))
            }
        }
    }
}

// The window with made-up music, to try things by hand: ./gradlew -p desktop tryIt -Psongs=folder
tasks.register<JavaExec>("tryIt") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "app.materialbox.music.TryIt"
    args(providers.gradleProperty("songs").getOrElse("songs"))
}
