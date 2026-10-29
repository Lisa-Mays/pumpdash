import groovy.json.JsonSlurper
import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinCompose)
}

// One user-facing version for both phones: expo.version in app.json, the same
// value the iPhone build reads through EAS.
val appVersionName: String = providers
    .fileContents(isolated.rootProject.projectDirectory.file("app.json"))
    .asText
    .map { text ->
        val expo = (JsonSlurper().parseText(text) as Map<*, *>)["expo"] as? Map<*, *>
        expo?.get("version") as? String ?: error("app.json has no expo.version")
    }
    .get()

// Google Play refuses an upload whose versionCode is not higher than every
// earlier one. build.bat passes minutes since 2026-01-01 UTC for Play bundles,
// so the number only ever goes up and there is no counter file to commit.
// Everyday builds stay at 1.
val playVersionCode: Int? = providers.gradleProperty("pumpdash.versionCode").orNull?.toInt()

// Google Play upload key. It lives in the user's home folder, outside the repo,
// so it can never be committed; build.bat creates it on the first Play bundle.
// -Ppumpdash.signing=<path to upload.properties> points somewhere else.
val uploadKeyFile: File = providers.gradleProperty("pumpdash.signing")
    .map { File(it) }
    .orElse(providers.systemProperty("user.home").map { File(it, ".pumpdash-signing/upload.properties") })
    .get()

val uploadKey: Properties? = providers
    .fileContents(objects.fileProperty().fileValue(uploadKeyFile))
    .asText
    .orNull
    ?.let { text -> Properties().apply { load(text.reader()) } }

if (playVersionCode != null && uploadKey == null) {
    throw GradleException(
        "No Google Play upload key at $uploadKeyFile. build.bat creates one the first " +
            "time the Play bundle option runs."
    )
}

android {
    namespace = "com.pumpdash.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.pumpdash.app"
        minSdk = 26
        targetSdk = 37
        versionCode = playVersionCode ?: 1
        versionName = appVersionName
    }

    signingConfigs {
        uploadKey?.let { key ->
            create("upload") {
                storeFile = File(uploadKeyFile.parentFile, key.getProperty("storeFile"))
                storePassword = key.getProperty("storePassword")
                keyAlias = key.getProperty("keyAlias")
                keyPassword = key.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks and renames the code; rules in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.window)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.datetime)
}
