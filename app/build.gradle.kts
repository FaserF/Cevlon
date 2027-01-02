import groovy.json.JsonSlurper
import java.time.LocalDate
import java.time.ZoneOffset

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun signingValue(property: String, vararg environments: String): String? =
    environments.firstNotNullOfOrNull { env ->
        providers.gradleProperty(property).orElse(providers.environmentVariable(env)).orNull?.takeIf { it.isNotBlank() }
    }

val releaseStore = signingValue("flick.signing.storeFile", "FLICK_KEYSTORE_FILE", "KEYSTORE_FILE")
val releaseStorePassword = signingValue("flick.signing.storePassword", "FLICK_KEYSTORE_PASSWORD", "KEYSTORE_PASSWORD", "ANDROID_KEYSTORE_PASSWORD")
val releaseAlias = signingValue("flick.signing.keyAlias", "FLICK_KEY_ALIAS", "KEY_ALIAS", "ANDROID_KEY_ALIAS")
val releaseKeyPassword = signingValue("flick.signing.keyPassword", "FLICK_KEY_PASSWORD", "KEY_PASSWORD", "ANDROID_KEY_PASSWORD")
val releaseSigning = listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword)
val signingConfigured = releaseSigning.any { it != null }
require(!signingConfigured || releaseSigning.all { !it.isNullOrBlank() }) {
    "Provide all four Flick signing settings, or omit them to build an unsigned release."
}

val tvOnly = providers.gradleProperty("tvOnly").orNull?.toBooleanStrictOrNull() ?: false
val targetAbi = providers.gradleProperty("targetAbi").orNull?.trim()?.takeIf { it.isNotBlank() }
val overrideVersionName = providers.gradleProperty("overrideVersionName").orNull?.trim()?.takeIf { it.isNotBlank() }
val overrideVersionCode = providers.gradleProperty("overrideVersionCode").orNull?.trim()?.toIntOrNull()
val skipMinify = providers.gradleProperty("skipMinify").orNull?.toBooleanStrictOrNull() ?: false
val appBuildDate = LocalDate.now(ZoneOffset.UTC).toString()
val appLinkPrivateHost = providers.gradleProperty("flick.appLinkPrivateHost")
    .orElse(providers.environmentVariable("FLICK_APP_LINK_HOST"))
    .orNull?.trim()?.lowercase()?.removePrefix("https://")?.removePrefix("http://")?.trimEnd('/')
    .orEmpty()

@Suppress("UNCHECKED_CAST")
val appIdentityMap: Map<String, Any?> = rootProject.file("app-identity.json").let { f ->
    if (f.isFile) JsonSlurper().parse(f) as Map<String, Any?> else emptyMap()
}
val idDisplayName = (appIdentityMap["displayName"] as? String)?.takeIf { it.isNotBlank() } ?: "Cevlon"
val idSlug = (appIdentityMap["slug"] as? String)?.takeIf { it.isNotBlank() } ?: "cevlon"
val idRepoSlug = (appIdentityMap["repoSlug"] as? String)?.takeIf { it.isNotBlank() } ?: "FaserF/cevlon"
val idRepoUrl = ((appIdentityMap["repoUrl"] as? String)?.takeIf { it.isNotBlank() } ?: "https://github.com/$idRepoSlug").trimEnd('/')
val idPagesUrl = run {
    val custom = (appIdentityMap["customDomain"] as? String).orEmpty().trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
    val manual = (appIdentityMap["pagesUrl"] as? String).orEmpty().trim()
    when {
        custom.isNotBlank() -> "https://$custom/"
        manual.isNotBlank() -> if (manual.endsWith("/")) manual else "$manual/"
        idRepoSlug.contains("/") -> {
            val (owner, repo) = idRepoSlug.split("/", limit = 2)
            "https://${owner.lowercase()}.github.io/$repo/"
        }
        else -> ""
    }
}
val idPackageId = (appIdentityMap["packageId"] as? String)?.takeIf { it.isNotBlank() } ?: "de.fabiseitz.launcher"
val idVersionName = (appIdentityMap["version"] as? String)?.takeIf { it.isNotBlank() } ?: "0.8.9-dev0"
val idVersionCode = (appIdentityMap["versionCode"] as? Number)?.toInt() ?: 8009
val idArtifactPrefix = (appIdentityMap["artifactPrefix"] as? String)?.takeIf { it.isNotBlank() } ?: idDisplayName

android {
    namespace = "app.flick.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    lint {
        targetSdk = 38
    }
    defaultConfig {
        applicationId = idPackageId
        minSdk = 26
        targetSdk = 37
        versionCode = overrideVersionCode ?: idVersionCode
        versionName = overrideVersionName ?: idVersionName
        androidResources {
            localeFilters += listOf("en", "de")
        }
        buildConfigField("Boolean", "TV_ONLY", tvOnly.toString())
        buildConfigField("String", "TARGET_ABI", "\"${targetAbi ?: "universal"}\"")
        buildConfigField("String", "APP_LINK_PRIVATE_HOST", "\"$appLinkPrivateHost\"")
        buildConfigField("String", "BUILD_DATE", "\"$appBuildDate\"")
        buildConfigField("String", "APP_DISPLAY_NAME", "\"$idDisplayName\"")
        buildConfigField("String", "APP_SLUG", "\"$idSlug\"")
        buildConfigField("String", "APP_REPO_SLUG", "\"$idRepoSlug\"")
        buildConfigField("String", "APP_REPO_URL", "\"$idRepoUrl\"")
        buildConfigField("String", "APP_PAGES_URL", "\"$idPagesUrl\"")
        buildConfigField("String", "APP_ARTIFACT_PREFIX", "\"$idArtifactPrefix\"")
        manifestPlaceholders["appDisplayName"] = idDisplayName
        manifestPlaceholders["appLinkPrivateHost"] = appLinkPrivateHost.ifBlank { "cevlon.invalid" }
        manifestPlaceholders["appLinkPrivateWildcardHost"] = if (appLinkPrivateHost.isNotBlank()) "*.$appLinkPrivateHost" else "*.cevlon.invalid"
        if (targetAbi != null) {
            ndk {
                abiFilters += targetAbi
            }
        }
    }
    if (tvOnly) {
        sourceSets {
            getByName("debug").manifest.srcFile("src/tvOnly/AndroidManifest.xml")
            getByName("release").manifest.srcFile("src/tvOnly/AndroidManifest.xml")
        }
    }
    flavorDimensions += "tier"
    productFlavors {
        create("standard") {
            dimension = "tier"
            buildConfigField("Boolean", "FULL_FLEET", "false")
        }
        create("fullFleet") {
            dimension = "tier"
            isDefault = true
            buildConfigField("Boolean", "FULL_FLEET", "true")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            if (tvOnly) {
                excludes += setOf("**/libonnxruntime*.so", "**/libonnxruntime4j_jni.so")
            }
        }
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/io.netty.versions.properties",
                "log4j2.xml",
            )
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        if (signingConfigured) create("release") {
            storeFile = file(releaseStore!!)
            storePassword = releaseStorePassword
            keyAlias = releaseAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = !skipMinify
            isShrinkResources = !skipMinify
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

val bundledPluginsRoot = layout.buildDirectory.dir("generated/bundled-plugins")
val syncBundledPlugins = tasks.register<Sync>("syncBundledPlugins") {
    from(rootProject.file("plugins"))
    into(bundledPluginsRoot.map { it.dir("plugins") })
}

val generatedWallpaperResRoot = layout.buildDirectory.dir("generated/wallpaper-res")
val syncWallpapersToRes = tasks.register<Sync>("syncWallpapersToRes") {
    from(rootProject.file("shared/tv-ui/src/commonMain/resources/wallpapers")) {
        include("cevlon_*.webp")
    }
    into(generatedWallpaperResRoot.map { it.dir("drawable-nodpi") })
}

android.sourceSets.getByName("main").assets.srcDir(bundledPluginsRoot.get().asFile)
android.sourceSets.getByName("main").res.srcDir(generatedWallpaperResRoot.get().asFile)
tasks.named("preBuild").configure {
    dependsOn(syncBundledPlugins, syncWallpapersToRes)
}

tasks.register<Test>("exportAndroidControlManifest") {
    group = "verification"
    description = "Exports app/build/control-manifest.json from AndroidControlTarget."
    val debugTest = tasks.named<Test>("testStandardDebugUnitTest")
    dependsOn(debugTest)
    testClassesDirs = debugTest.get().testClassesDirs
    classpath = debugTest.get().classpath
    filter {
        includeTestsMatching("app.flick.tv.control.AndroidControlTargetTest.exportsManifestJson")
    }
    systemProperty("control.manifest.out", layout.buildDirectory.file("control-manifest.json").get().asFile.absolutePath)
}

configurations.all {
    exclude(group = "com.google.protobuf", module = "protobuf-javalite")
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
}

dependencies {
    implementation(libs.faserf.ambilight.core)
    implementation(libs.faserf.common)
    implementation(libs.faserf.design.tokens)
    implementation(project(":shared:tv-ui-android"))
    implementation(libs.faserf.widget.ui)
    implementation(libs.faserf.widget.glance)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(project(":core:cinema-engine"))
    implementation(libs.faserf.video.engine)
    implementation(project(":feature:ha-mqtt-bridge"))
    implementation(project(":feature:hermes-jarvis"))
    implementation(project(":feature:media-hub-ecosystem"))
    implementation(project(":feature:cinema"))
    implementation(project(":feature:video-hub"))
    implementation(project(":feature:shorts-hub"))
    implementation(project(":feature:plugin-store"))
    implementation(project(":feature:antigravity"))
    implementation(project(":feature:launcher-ux"))
    implementation(project(":feature:privatedns"))
    implementation(project(":feature:pixel-ai"))
    implementation(project(":feature:integrations"))
    implementation(project(":feature:streaming-hub"))
    implementation(project(":feature:messaging-hub"))
    implementation(project(":feature:app-store"))
    implementation(project(":feature:google-home"))
    implementation(project(":feature:nexscore"))
    implementation(project(":feature:tv-remote"))
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.faserf.updater.core)
    implementation(libs.faserf.ai.transport.core)
    implementation(libs.faserf.updater.ui)
    implementation(libs.faserf.updater.shizuku)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.faserf.updater.root)
    implementation(libs.faserf.virtual.apps.core)
    implementation(libs.faserf.settings.ui)
    implementation(libs.faserf.tv.remote.core)
    implementation(libs.faserf.hermes.virtual.apps)
    implementation(libs.faserf.automation.core)
    implementation(libs.faserf.cast.core)
    implementation(libs.faserf.cinema.protocol.core)
    implementation(libs.faserf.video.bridge.core)
    implementation(libs.faserf.wellbeing.core)
    implementation(libs.faserf.shorts.core)
    implementation(libs.faserf.media.core)
    implementation(libs.faserf.plugin.core)
    implementation(libs.faserf.plugin.hub.ui)
    implementation(libs.faserf.mini.os.kernel)
    implementation(libs.faserf.wallpaper.style.core)
    implementation(libs.faserf.notify.core)
    implementation(libs.faserf.notify.android)
    implementation(libs.faserf.issue.reporter.core)
    implementation(libs.faserf.integration.core)
    implementation(libs.faserf.universal.search.core)
    implementation(libs.faserf.pwa.engine.core)
    implementation(libs.faserf.app.control.core)
    implementation(libs.faserf.config.backup.core)
    implementation(libs.faserf.switchcraft.core)
    implementation(libs.faserf.profiles.core)
    implementation(libs.faserf.weather.core)
    implementation(libs.faserf.transit.core)
    implementation(libs.markdown.renderer.m3)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.webrtc.android)
    implementation(libs.zxing.core)
    if (!tvOnly) {
        "fullFleetImplementation"(libs.onnxruntime.android)
    }
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
