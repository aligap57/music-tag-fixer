import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Reuse the existing pure-JVM core sources in place so the Android module and
// its release signing stay untouched. The Android UI package is excluded.
sourceSets.named("main") {
    kotlin.srcDir(rootProject.file("app/src/main/java"))
}

// The Android UI package is excluded except for the pure-Compose files shared with the Mac app
// (Material 3 palettes / shapes and the player icons).
val sharedAppFiles = setOf("Palettes.kt", "PlayerIcons.kt")
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin") {
    exclude { el ->
        val p = el.file.invariantSeparatorsPath
        p.contains("/ir/musictag/app/") && el.file.name !in sharedAppFiles
    }
}

tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("app/src/main/res/font")) {
        into("fonts")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core-desktop:1.7.3")
    implementation("net.jthink:jaudiotagger:3.0.1")
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

val ffmpegVersion = "b6.1.1"
val ffmpegUrl = "https://github.com/eugeneware/ffmpeg-static/releases/download/$ffmpegVersion/ffmpeg-darwin-arm64.gz"
val ffmpegSha256 = "8923876afa8db5585022d7860ec7e589af192f441c56793971276d450ed3bbfa"
val ffmpegLicenseUrl = "https://github.com/eugeneware/ffmpeg-static/releases/download/$ffmpegVersion/darwin-arm64.LICENSE"
val ffmpegDir = layout.projectDirectory.dir("packaging/macos")
val ffmpegFile = ffmpegDir.file("ffmpeg")

fun sha256(file: java.io.File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

val downloadMacFfmpeg by tasks.registering {
    group = "packaging"
    description = "Download the static macOS arm64 ffmpeg binary into packaging/macos/"
    outputs.file(ffmpegFile)
    doLast {
        val dest = ffmpegFile.asFile
        dest.parentFile.mkdirs()
        val gz = dest.resolveSibling("ffmpeg-darwin-arm64.gz")
        val already = dest.exists() && dest.length() > 1_000_000
        if (!already) {
            logger.lifecycle("Downloading $ffmpegUrl")
            URI(ffmpegUrl).toURL().openStream().use { input ->
                gz.outputStream().use { output -> input.copyTo(output) }
            }
            val hash = sha256(gz)
            check(hash == ffmpegSha256) {
                "ffmpeg gzip sha256 mismatch: expected $ffmpegSha256, got $hash"
            }
            GZIPInputStream(gz.inputStream()).use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest.setExecutable(true, false)
            gz.delete()
        }
        val license = dest.resolveSibling("ffmpeg-LICENSE.txt")
        if (!license.exists()) {
            runCatching {
                URI(ffmpegLicenseUrl).toURL().openStream().use { input ->
                    license.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        logger.lifecycle("ffmpeg ready: ${dest.length()} bytes")
    }
}

tasks.matching {
    val n = it.name
    n.contains("AppResources", ignoreCase = true) ||
        n.startsWith("package") ||
        n.contains("packageDmg", ignoreCase = true) ||
        n.contains("packageDistributionForCurrentOS", ignoreCase = true)
}.configureEach {
    if (name != "downloadMacFfmpeg") dependsOn(downloadMacFfmpeg)
}

// The app-resources Sync drops the executable bit (mac-1.0.0 shipped a -rw-r--r-- ffmpeg), so restore it.
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    (this as Sync).filesMatching("**/ffmpeg") {
        permissions { unix("rwxr-xr-x") }
    }
}

// jpackage drops it again when building the app image; fix the image too (the app also copies ffmpeg to a
// private executable location at runtime if needed).
tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach {
    doLast {
        project.layout.buildDirectory.dir("compose/binaries").get().asFile.walkTopDown()
            .filter { it.isFile && it.name == "ffmpeg" }
            .forEach { it.setExecutable(true, false) }
    }
}

compose.desktop {
    application {
        mainClass = "ir.musictag.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "Music Tag Fixer"
            packageVersion = "1.1.0"
            description = "Identify songs and fix their tags"
            vendor = "aligap57"
            copyright = "© 2026 aligap57"
            // jlink keeps only these JDK modules in the bundled runtime. jdk.crypto.ec is needed for HTTPS
            // (Shazam, iTunes, Deezer, lyrics); jdk.unsupported / java.instrument were suggested by suggestRuntimeModules.
            modules("java.instrument", "jdk.unsupported", "jdk.crypto.ec", "java.logging", "java.naming", "java.sql")
            appResourcesRootDir.set(project.layout.projectDirectory.dir("packaging"))
            macOS {
                bundleID = "ir.musictag.desktop"
                iconFile.set(project.file("icon.icns"))
                dockName = "Music Tag Fixer"
            }
        }
    }
}
