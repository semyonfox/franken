pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven.mozilla.org/maven2/")
        // tesseract4android is only published on jitpack. exclusive so jitpack serves nothing else
        // and this module comes from nowhere else. bump the version here with app/build.gradle.kts
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeVersion("cz.adaptech.tesseract4android", "tesseract4android", "4.9.0") }
        }
    }
}
rootProject.name = "Franken"
include(":app")
