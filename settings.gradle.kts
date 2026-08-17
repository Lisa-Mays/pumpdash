pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        // Added when the Android app lands (AGP is only published to Google's repo):
        // google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // google()
    }
}

rootProject.name = "PumpDash"

include(":shared")

// Added as each app target is built:
// include(":androidApp")
