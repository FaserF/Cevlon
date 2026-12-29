// SPDX-License-Identifier: GPL-3.0-only
// Local Cevlon identity override applied at startup so shared `de.faserf:faserf-common`
// remains free of app-specific package IDs.
package app.flick.tv

import de.faserf.common.ProjectIdentityDefaults

object CevlonIdentityDefaults {
    const val DISPLAY_NAME: String = "Cevlon"
    const val SHORT_NAME: String = "Cevlon"
    const val SLUG: String = "cevlon"
    const val SERVICE_ID: String = "cevlon-hub"
    const val REPO_SLUG: String = "FaserF/cevlon"
    const val REPO_URL: String = "https://github.com/FaserF/cevlon"
    const val PAGES_URL: String = "https://faserf.github.io/cevlon/"
    const val PAGES_HOST: String = "faserf.github.io/cevlon"
    const val RELEASES_URL: String = "https://github.com/FaserF/cevlon/releases"
    const val CHANGELOG_URL: String = "https://github.com/FaserF/cevlon/blob/main/CHANGELOG.md"
    const val URI_SCHEME: String = "cevlon"
    const val PACKAGE_ID: String = "de.fabiseitz.launcher"
    const val VERSION: String = "0.10.2-dev0"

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
