plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.feature.privatedns"
}

dependencies {
    api(libs.faserf.common)
    api(libs.faserf.privatedns.core)
    implementation(libs.faserf.cast.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.faserf.widget.glance)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
