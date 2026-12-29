plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.streaminghub"
}

dependencies {
    api(libs.faserf.common)
    implementation(project(":feature:ha-mqtt-bridge"))
    api(libs.faserf.streaming.hub.core)
    api(libs.faserf.plugin.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
