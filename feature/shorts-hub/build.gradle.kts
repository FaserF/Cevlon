plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.shortshub"
}

dependencies {
    api(libs.faserf.common)
    api(libs.faserf.video.engine)
    api(libs.faserf.wellbeing.core)
    api(libs.faserf.shorts.core)
    implementation(libs.faserf.media.core)
    implementation(libs.faserf.pwa.engine.core)
    implementation(libs.faserf.notify.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(libs.faserf.virtual.apps.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
