plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.antigravity"
}

dependencies {
    api(libs.faserf.common)
    implementation(libs.faserf.notify.android)
    api(libs.faserf.agy.core)
    implementation(libs.faserf.compose.designsystem)
    implementation(libs.faserf.hermes.virtual.apps)
    implementation(libs.faserf.updater.shizuku)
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
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
