plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.hermesjarvis"
    flavorDimensions += "tier"
    productFlavors {
        create("standard") { dimension = "tier" }
        create("fullFleet") { dimension = "tier" }
    }
}

dependencies {
    api(libs.faserf.common)
    implementation(project(":feature:ha-mqtt-bridge"))
    implementation(libs.faserf.automation.core)
    implementation(libs.faserf.integration.core)
    implementation(libs.faserf.transit.core)
    implementation(libs.faserf.privatedns.core)
    implementation(libs.faserf.virtual.apps.core)
    implementation(libs.faserf.hermes.virtual.apps)
    implementation(libs.faserf.notify.core)
    implementation(libs.faserf.notify.android)
    implementation(libs.faserf.ai.transport.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.faserf.widget.glance)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
}
