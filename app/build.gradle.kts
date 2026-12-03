plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

import java.io.File
import java.util.Locale

fun bumpVersionName(current: String): String {
    val parts = current.trim().split(".").toMutableList()
    val lastIdx = parts.lastIndex
    val lastNum = if (lastIdx >= 0) parts[lastIdx].toIntOrNull() else null
    return if (lastNum != null) {
        parts[lastIdx] = (lastNum + 1).toString()
        parts.joinToString(".")
    } else {
        "$current.1"
    }
}

val requestedTasks = gradle.startParameter.taskNames
val isApkOrBundleBuild = requestedTasks.any {
    it.contains("assemble", ignoreCase = true) || it.contains("bundle", ignoreCase = true)
}
val skipAutoVersionBump = project.hasProperty("skipAutoVersionBump")
val shouldAutoBumpVersion = isApkOrBundleBuild && !skipAutoVersionBump

var resolvedVersionCode = 0
var resolvedVersionName = ""
var versionPersistedThisBuild = false

android {
    namespace = "com.yourname.remotecontrol"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.yourname.remotecontrol"
        minSdk = 29
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"

        if (shouldAutoBumpVersion) {
            versionCode = (versionCode ?: 1) + 1
            versionName = bumpVersionName(versionName ?: "1.0")
        }
        resolvedVersionCode = versionCode ?: 1
        resolvedVersionName = versionName ?: "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            // Bật R8 shrink để có APK nhẹ nhất
            isMinifyEnabled = true
            isShrinkResources = true
            // Ký bằng debug keystore để cài được ngay (không cần keystore riêng)
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = libs.versions.composeCompiler.get()
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // NanoHTTPD - lightweight HTTP server
    implementation(libs.nanohttpd)

    // OkHttp - HTTP client
    implementation(libs.okhttp)

    debugImplementation(libs.androidx.ui.tooling)
}

fun persistBumpedVersion(
    gradleFile: File,
    versionJsonFile: File,
    newCode: Int,
    newName: String,
    syncVersionJson: Boolean
) {
    if (!versionPersistedThisBuild) {
        val original = gradleFile.readText(Charsets.UTF_8)
        var updated = original.replaceFirst(
            Regex("""\bversionCode\s*=\s*\d+"""),
            "versionCode = $newCode"
        )
        updated = updated.replaceFirst(
            Regex("""\bversionName\s*=\s*"[^"]+""""),
            """versionName = "$newName""""
        )
        if (updated != original) {
            gradleFile.writeText(updated, Charsets.UTF_8)
        }
        versionPersistedThisBuild = true
    }

    if (syncVersionJson && versionJsonFile.exists()) {
        val jsonOriginal = versionJsonFile.readText(Charsets.UTF_8)
        var jsonUpdated = jsonOriginal.replaceFirst(
            Regex(""""versionCode"\s*:\s*\d+"""),
            """"versionCode": $newCode"""
        )
        jsonUpdated = jsonUpdated.replaceFirst(
            Regex(""""versionName"\s*:\s*"[^"]+""""),
            """"versionName": "$newName""""
        )
        if (jsonUpdated != jsonOriginal) {
            versionJsonFile.writeText(jsonUpdated, Charsets.UTF_8)
        }
    }
}

fun syncReadmeLatestRelease(
    readmeFile: File,
    versionJsonFile: File,
    newCode: Int,
    newName: String,
    apkFile: File
) {
    if (!readmeFile.exists()) return
    val content = readmeFile.readText(Charsets.UTF_8)
    val startMarker = "<!-- LATEST_RELEASE_START -->"
    val endMarker = "<!-- LATEST_RELEASE_END -->"
    val startIdx = content.indexOf(startMarker)
    val endIdx = content.indexOf(endMarker)
    if (startIdx < 0 || endIdx <= startIdx) return

    val sizeMb = if (apkFile.exists()) {
        String.format(Locale.US, "%.2f MB", apkFile.length() / (1024.0 * 1024.0))
    } else {
        "N/A"
    }
    var changelog = ""
    if (versionJsonFile.exists()) {
        val jsonText = versionJsonFile.readText(Charsets.UTF_8)
        changelog = Regex(""""changelog"\s*:\s*"((?:\\.|[^"\\])*)"""")
            .find(jsonText)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\n", " ")
            .orEmpty()
    }
    val changelogLine = if (changelog.isNotBlank()) "\n- **Thay đổi**: $changelog" else ""
    val block = """
        |$startMarker
        |## Phiên bản mới nhất
        |
        |- **Version**: `v$newName` (`versionCode = $newCode`)
        |- **APK Release**: [update/app-release.apk](update/app-release.apk) (`$sizeMb`)$changelogLine
        |$endMarker
    """.trimMargin()

    val updated = content.substring(0, startIdx) + block + content.substring(endIdx + endMarker.length)
    if (updated != content) {
        readmeFile.writeText(updated, Charsets.UTF_8)
    }
}

afterEvaluate {
    if (shouldAutoBumpVersion) {
        val gradleFile = project.buildFile
        val versionJsonFile = rootProject.file("update/version.json")
        val readmeFile = rootProject.file("README.md")
        val targetUpdateApk = rootProject.file("update/app-release.apk")
        val builtReleaseApk = layout.buildDirectory.file("outputs/apk/release/app-release.apk")

        tasks.matching { it.name == "assembleDebug" }.configureEach {
            doLast {
                persistBumpedVersion(
                    gradleFile = gradleFile,
                    versionJsonFile = versionJsonFile,
                    newCode = resolvedVersionCode,
                    newName = resolvedVersionName,
                    syncVersionJson = false
                )
                logger.lifecycle("Auto-bumped version -> v$resolvedVersionName (versionCode=$resolvedVersionCode)")
            }
        }

        tasks.matching { it.name == "assembleRelease" }.configureEach {
            doLast {
                persistBumpedVersion(
                    gradleFile = gradleFile,
                    versionJsonFile = versionJsonFile,
                    newCode = resolvedVersionCode,
                    newName = resolvedVersionName,
                    syncVersionJson = true
                )
                val apkFile = builtReleaseApk.get().asFile
                if (apkFile.exists()) {
                    targetUpdateApk.parentFile.mkdirs()
                    apkFile.copyTo(targetUpdateApk, overwrite = true)
                }
                syncReadmeLatestRelease(
                    readmeFile = readmeFile,
                    versionJsonFile = versionJsonFile,
                    newCode = resolvedVersionCode,
                    newName = resolvedVersionName,
                    apkFile = targetUpdateApk
                )
                logger.lifecycle("Auto-bumped release -> v$resolvedVersionName (versionCode=$resolvedVersionCode)")
            }
        }
    }
}