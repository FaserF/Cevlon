// SPDX-License-Identifier: GPL-3.0-only
// Local Cevlon identity override applied at startup so shared `de.faserf:faserf-common`
// remains free of app-specific package IDs.
package app.flick.tv

import de.faserf.common.ProjectIdentityDefaults

object CevlonIdentityDefaults {
    val DISPLAY_NAME: String = BuildConfig.APP_DISPLAY_NAME
    val SHORT_NAME: String = BuildConfig.APP_DISPLAY_NAME
    val SLUG: String = BuildConfig.APP_SLUG
    val SERVICE_ID: String = "${BuildConfig.APP_SLUG}-hub"
    val REPO_SLUG: String = BuildConfig.APP_REPO_SLUG
    val REPO_URL: String = BuildConfig.APP_REPO_URL
    val PAGES_URL: String = BuildConfig.APP_PAGES_URL
    val PAGES_HOST: String = BuildConfig.APP_PAGES_URL.removePrefix("https://").removePrefix("http://").trimEnd('/')
    val RELEASES_URL: String = "${BuildConfig.APP_REPO_URL}/releases"
    val CHANGELOG_URL: String = "${BuildConfig.APP_REPO_URL}/blob/main/CHANGELOG.md"
    val URI_SCHEME: String = BuildConfig.APP_SLUG
    val PACKAGE_ID: String = BuildConfig.APPLICATION_ID
    val VERSION: String = BuildConfig.VERSION_NAME

    fun apply() {
        ProjectIdentityDefaults.configure(
            displayName = DISPLAY_NAME,
            shortName = SHORT_NAME,
            slug = SLUG,
            serviceId = SERVICE_ID,
            repoSlug = REPO_SLUG,
            repoUrl = REPO_URL,
            pagesUrl = PAGES_URL,
            pagesHost = PAGES_HOST,
            releasesUrl = RELEASES_URL,
            changelogUrl = CHANGELOG_URL,
            uriScheme = URI_SCHEME,
            packageId = PACKAGE_ID,
            version = VERSION,
        )
    }
}
