// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("cevlon.android.compose")
}

android {
    namespace = "de.faserf.cevlon.tvui"
    sourceSets["main"].kotlin.srcDir("../tv-ui/src/commonMain/kotlin")
    sourceSets["main"].resources.srcDir("../tv-ui/src/commonMain/resources")
}

dependencies {
    api(libs.faserf.tv.ui.core)
    api(libs.faserf.tv.shell.core)
    implementation(libs.kotlinx.coroutines.core)
}
