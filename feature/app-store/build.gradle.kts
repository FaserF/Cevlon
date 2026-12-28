// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("cevlon.android.compose")
}
// Opt-in override for fullFleet (defaults to true for fullFleet; false disables gplayapi everywhere).
// standard flavor NEVER bundles gplayapi so OTA remains <= 64 MiB.
val enableGplayApi: Boolean = providers.gradleProperty("smarthomelauncher.enableGplayApi")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: true

android {
    namespace = "de.faserf.appstore.feature"
    flavorDimensions += "tier"
    productFlavors {
        create("standard") {
            dimension = "tier"
        }
        create("fullFleet") {
            dimension = "tier"
        }
    }
    sourceSets {
        getByName("standard") {
            java.srcDir("src/gplayDisabled/java")
            kotlin.srcDir("src/gplayDisabled/java")
        }
        getByName("fullFleet") {
            val dir = if (enableGplayApi) "src/gplayEnabled/java" else "src/gplayDisabled/java"
            java.srcDir(dir)
            kotlin.srcDir(dir)
        }
    }
}

dependencies {
    api(libs.faserf.common)
    implementation(project(":feature:ha-mqtt-bridge"))
    api(libs.faserf.app.store.core)
    implementation(libs.faserf.plugin.core)
    implementation(libs.faserf.updater.core)
    implementation(libs.faserf.updater.shizuku)
    implementation(libs.faserf.updater.root)
    implementation(libs.faserf.compose.designsystem)
    if (enableGplayApi) {
        "fullFleetImplementation"(libs.auroraoss.gplayapi)
    }
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.coil.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
