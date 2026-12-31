plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.nexscoreui"
}

dependencies {
    api(libs.faserf.common)
    api(libs.faserf.nexscore.core)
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
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.faserf.widget.glance)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
