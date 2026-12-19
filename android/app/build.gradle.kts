plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// x86_64 for the emulator, arm64 for a real phone: -Pabi=arm64-v8a
val abi = (project.findProperty("abi") as String?) ?: "x86_64"
val geckoArtifact = if (abi == "arm64-v8a") "geckoview-arm64-v8a" else "geckoview-x86_64"

android {
    namespace = "ie.semyon.franken"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "ie.semyon.franken"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.2.5"
        ndk { abiFilters += abi }
        buildConfigField("boolean", "BENCH", "false")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
        // release code plus timing marks and a remote control for tools/bench, never shipped
        create("bench") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            isProfileable = true
            buildConfigField("boolean", "BENCH", "true")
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

    packaging { jniLibs { useLegacyPackaging = true } }

    // the default pattern drops asset folders starting with _, which removes ublock's _locales
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

dependencies {
    implementation("org.mozilla.geckoview:$geckoArtifact:162.0.20261214154921")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
}
