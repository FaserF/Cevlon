// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.faserf.cevlon.tvui"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
    }
    sourceSets["main"].kotlin.srcDir("../tv-ui/src/commonMain/kotlin")
    sourceSets["main"].resources.srcDir("../tv-ui/src/commonMain/resources")
}

dependencies {
    api("de.faserf:tv-ui-core:12.0.4")
    api("de.faserf:tv-shell-core:12.0.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
}
