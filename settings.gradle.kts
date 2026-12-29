pluginManagement {
    includeBuild("build-logic")
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        exclusiveContent {
            forRepository { maven("https://maven.edde746.dev/") }
            filter { includeGroup("dev.edde746") }
        }
        google()
        mavenCentral()
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/FaserF/repo-template")
            credentials {
                username = providers.gradleProperty("gpr.user")
                    .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                    .getOrElse("")
                password = providers.gradleProperty("gpr.key")
                    .orElse(providers.environmentVariable("PACKAGES_READ_TOKEN"))
                    .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                    .getOrElse("")
            }
        }
    }
}
rootProject.name = "Cevlon"
include(
    ":app",
    ":core:cinema-engine",
    ":feature:ha-mqtt-bridge",
    ":feature:hermes-jarvis",
    ":feature:media-hub-ecosystem",
    ":feature:cinema",
    ":feature:video-hub",
    ":feature:shorts-hub",
    ":feature:plugin-store",
    ":feature:antigravity",
    ":feature:launcher-ux",
    ":feature:privatedns",
    ":feature:pixel-ai",
    ":feature:integrations",
    ":feature:streaming-hub",
    ":feature:messaging-hub",
    ":feature:app-store",
    ":feature:google-home",
    ":feature:nexscore",
    ":feature:tv-remote",
)

if (file("desktop/app/build.gradle.kts").exists()) {
    include(":app-desktop")
    project(":app-desktop").projectDir = file("desktop/app")
}
if (file("shared/tv-ui-android/build.gradle.kts").exists()) {
    include(":shared:tv-ui-android")
    project(":shared:tv-ui-android").projectDir = file("shared/tv-ui-android")
}
if (file("shared/tv-ui-desktop/build.gradle.kts").exists()) {
    include(":shared:tv-ui-desktop")
    project(":shared:tv-ui-desktop").projectDir = file("shared/tv-ui-desktop")
}

apply(from = "gradle/faserf-substitutions.settings.gradle.kts")
