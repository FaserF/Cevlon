plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.cinema"
}

dependencies {
    api(libs.faserf.common)
    implementation(libs.faserf.recommendation.core)
    api(project(":core:cinema-engine"))
    api(libs.faserf.cinema.protocol.core)
    api(libs.faserf.cast.core)
    api(libs.faserf.video.bridge.core)
    api(libs.faserf.integration.core)
    implementation(libs.faserf.integration.android.ui)
    implementation(libs.faserf.compose.designsystem)
    implementation(libs.faserf.media.core)
    implementation(libs.faserf.notify.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.security.crypto)
    implementation(libs.coil.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
