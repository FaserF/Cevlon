// SPDX-License-Identifier: GPL-3.0-only
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
    }
}

sourceSets["main"].kotlin.srcDir("../tv-ui/src/commonMain/kotlin")
sourceSets["main"].resources.srcDir("../tv-ui/src/commonMain/resources")

dependencies {
    api(libs.faserf.tv.ui.core.desktop)
    api(libs.faserf.tv.shell.core)
    api(compose.desktop.currentOs)
    api(compose.material3)
    api(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.core)
}
