// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("cevlon.android.compose")
}
val enableGoogleHomeSdk: Boolean = providers.gradleProperty("cevlon.enableGoogleHomeSdk")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false

android {
    namespace = "de.faserf.googlehome"
    sourceSets {
        getByName("main") {
            val dir = if (enableGoogleHomeSdk) "src/homeSdkEnabled/java" else "src/homeSdkDisabled/java"
            java.directories.add(dir)
            kotlin.directories.add(dir)
        }
        if (enableGoogleHomeSdk) {
            getByName("test") {
                java.directories.add("src/homeSdkEnabledTest/java")
                kotlin.directories.add("src/homeSdkEnabledTest/java")
            }
        }
    }
}

dependencies {
    api(libs.faserf.common)
    api(project(":feature:ha-mqtt-bridge"))
    api(project(":feature:pixel-ai"))
    api(libs.faserf.google.home.core)
    api(libs.faserf.plugin.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(libs.play.services.home)
    // Optional local/private HomeClient & play-services-home-types SDK bindings plug into src/homeSdkEnabled/java.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
