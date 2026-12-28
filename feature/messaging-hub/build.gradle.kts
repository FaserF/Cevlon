plugins {
    id("cevlon.android.compose")
}
val enableTdlib: Boolean = providers.gradleProperty("smarthomelauncher.enableTdlib")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false

android {
    namespace = "de.faserf.messaginghub"

    sourceSets {
        getByName("main") {
            val dir = if (enableTdlib) "src/tdlibEnabled/java" else "src/tdlibDisabled/java"
            java.srcDir(dir)
            kotlin.srcDir(dir)
        }
    }

}

dependencies {
    api(libs.faserf.common)
    api(project(":feature:ha-mqtt-bridge"))
    api(libs.faserf.messaging.hub.core)
    api(libs.faserf.plugin.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)

    if (enableTdlib) {
        implementation(libs.tdlib.core)
        implementation(libs.tdlib.ktx)
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
