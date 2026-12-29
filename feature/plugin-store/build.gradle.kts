plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.pluginstore"
}

dependencies {
    api(libs.faserf.common)
    api(libs.faserf.plugin.core)
    api(libs.faserf.plugin.hub.ui)
    api(libs.faserf.mini.os.kernel)
    api(libs.faserf.pwa.engine.core)
    implementation(libs.faserf.media.core)
    implementation(libs.faserf.updater.core)
    implementation(libs.faserf.cinema.protocol.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(libs.okhttp)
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
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
