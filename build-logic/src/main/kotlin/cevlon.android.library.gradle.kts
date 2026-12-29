// SPDX-License-Identifier: GPL-3.0-only
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    id("com.android.library")
}

private fun resolveAppDisplayName(project: org.gradle.api.Project): String {
    val identityFile = project.rootProject.file("app-identity.json")
    if (!identityFile.isFile) return "Cevlon"
    val match = Regex(""""displayName"\s*:\s*"([^"]+)"""").find(identityFile.readText(Charsets.UTF_8))
    return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "Cevlon"
}

extensions.configure<LibraryExtension> {
    val appDisplayName = resolveAppDisplayName(project)
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    lint {
        targetSdk = 38
    }
    defaultConfig {
        minSdk = 26
        manifestPlaceholders["appDisplayName"] = appDisplayName
        val consumerRules = file("consumer-rules.pro")
        if (consumerRules.exists()) {
            consumerProguardFiles(consumerRules)
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        targetSdk = 38
        unitTests.isReturnDefaultValues = true
    }
}

extensions.configure<KotlinAndroidProjectExtension> {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
