import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val harfbuzzVersion = "15.2.0"
val harfbuzzSha256 = "5198d225b59c3d5165aa07c53f5ca7ca9e5cda2fc250b23bd77420566bb66f63"
val pinnedNdkVersion = "28.2.13676358"
val pinnedCmakeVersion = "3.22.1"

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    BufferedInputStream(file.inputStream()).use { input ->
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val harfbuzzArchiveUrl = "https://github.com/harfbuzz/harfbuzz/archive/refs/tags/$harfbuzzVersion.zip"
val harfbuzzCacheDir = File(gradle.gradleUserHomeDir, "caches/hyperfonts-third-party")
val harfbuzzArchive = File(harfbuzzCacheDir, "harfbuzz-$harfbuzzVersion.zip")
val harfbuzzSourceDir = layout.buildDirectory.dir("third_party/harfbuzz")

val prepareHarfBuzzSource = tasks.register("prepareHarfBuzzSource") {
    group = "hyperfonts"
    description = "Download, SHA-256 verify and unpack pinned HarfBuzz $harfbuzzVersion source"
    inputs.property("harfbuzzVersion", harfbuzzVersion)
    inputs.property("harfbuzzSha256", harfbuzzSha256)
    val markerFile = harfbuzzSourceDir.map { it.file(".harfbuzz-$harfbuzzVersion.ok") }
    outputs.file(markerFile)

    doLast {
        val dest = harfbuzzSourceDir.get().asFile
        val marker = markerFile.get().asFile
        if (marker.isFile && marker.readText().trim() == harfbuzzSha256 &&
            File(dest, "src/harfbuzz-subset.cc").isFile
        ) {
            return@doLast
        }

        harfbuzzCacheDir.mkdirs()
        if (!harfbuzzArchive.isFile || sha256Of(harfbuzzArchive) != harfbuzzSha256) {
            val partial = File(harfbuzzCacheDir, harfbuzzArchive.name + ".part")
            try {
                URI(harfbuzzArchiveUrl).toURL().openStream().use { input ->
                    BufferedOutputStream(FileOutputStream(partial)).use { output ->
                        input.copyTo(output, 1 shl 16)
                    }
                }
                val actual = sha256Of(partial)
                check(actual == harfbuzzSha256) {
                    "HarfBuzz $harfbuzzVersion SHA-256 mismatch: expected $harfbuzzSha256, got $actual"
                }
                if (harfbuzzArchive.isFile) check(harfbuzzArchive.delete())
                check(partial.renameTo(harfbuzzArchive)) {
                    "Failed to move verified HarfBuzz archive into $harfbuzzArchive"
                }
            } finally {
                if (partial.isFile) partial.delete()
            }
        }

        if (dest.isDirectory) check(dest.deleteRecursively())
        check(dest.mkdirs())
        val prefix = "harfbuzz-$harfbuzzVersion/"
        val canonicalDest = dest.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(harfbuzzArchive.inputStream())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                check(name.startsWith(prefix)) { "Unexpected entry in HarfBuzz archive: $name" }
                val relative = name.removePrefix(prefix)
                if (relative.isEmpty()) {
                    zip.closeEntry()
                    continue
                }
                val target = File(dest, relative)
                check(target.canonicalPath.startsWith(canonicalDest)) {
                    "Unsafe entry in HarfBuzz archive: $name"
                }
                target.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(target)).use { output ->
                    zip.copyTo(output, 1 shl 16)
                }
                zip.closeEntry()
            }
        }
        check(File(dest, "src/harfbuzz-subset.cc").isFile) {
            "Unpacked HarfBuzz source is missing src/harfbuzz-subset.cc"
        }
        marker.writeText(harfbuzzSha256)
    }
}

tasks.matching {
    it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake")
}.configureEach {
    dependsOn(prepareHarfBuzzSource)
}

android {
    namespace = "com.hyper.fonts"
    // Compose BOM 2026.12.00 (Compose 1.13.1) AAR metadata requires API 37.1.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    ndkVersion = pinnedNdkVersion

    defaultConfig {
        applicationId = "com.hyper.fonts"
        minSdk = 37
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DHARFBUZZ_SRC_DIR=${harfbuzzSourceDir.get().asFile.absolutePath.replace('\\', '/')}",
                    "-DANDROID_STL=c++_static",
                )
                cppFlags += listOf("-std=c++17", "-O2")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = pinnedCmakeVersion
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)

    implementation(libs.libsu.core)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
