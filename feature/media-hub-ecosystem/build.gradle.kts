plugins {
    id("cevlon.android.compose")
}
android {
    namespace = "de.faserf.mediahub"
}

dependencies {
    api(libs.faserf.common)
    implementation(libs.faserf.notify.android)
    api(libs.faserf.media.core)
    api(libs.faserf.cinema.protocol.core)
    api(libs.faserf.cast.core)
    implementation(libs.faserf.pwa.engine.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.media)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.faserf.widget.glance)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.webkit)
    implementation(libs.coil.compose)
    implementation(libs.zxing.core)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    implementation(libs.librespot.player) {
        artifact { classifier = "thin" }
        exclude(group = "org.apache.logging.log4j")
        exclude(group = "xyz.gianlu.librespot", module = "librespot-sink")
    }
    implementation(libs.librespot.lib) {
        exclude(group = "org.apache.logging.log4j")
    }
    implementation(libs.slf4j.nop)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
