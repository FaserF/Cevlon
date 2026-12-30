plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.feature.integrations"
}

dependencies {
    api(libs.faserf.common)
    implementation(libs.faserf.notify.android)
    api(libs.faserf.integration.core)
    api(libs.faserf.transit.core)
    api(libs.faserf.integration.android.ui)
    api(libs.faserf.privatedns.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.faserf.widget.glance)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
