plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.launcherux"
}

dependencies {
    api(libs.faserf.common)
    implementation(libs.faserf.notify.android)
    implementation(libs.faserf.tv.remote.core)
    implementation(libs.faserf.updater.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.activity.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
}
