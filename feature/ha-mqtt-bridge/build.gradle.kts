plugins {
    id("cevlon.android.library")
}
android {
    namespace = "de.faserf.hamqtt"

}

dependencies {
    api(libs.faserf.common)
    api(libs.faserf.automation.core)
    api(libs.faserf.remote.settings.core)
    api(libs.faserf.device.mesh.core)
    api(libs.faserf.phone.link.core)
    implementation(libs.faserf.notify.core)
    implementation(libs.faserf.notify.android)
    api(libs.faserf.updater.core)
    implementation(libs.faserf.updater.shizuku)
    implementation(libs.shizuku.provider)
    implementation(libs.faserf.updater.root)
    implementation(libs.faserf.virtual.apps.core)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.media)
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.dadb)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
