// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import app.flick.tv.vapp.VirtualAppIdentityCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainActivityRecentsPolicyTest {
    private fun readManifest(): String {
        val file = File("src/main/AndroidManifest.xml")
            .takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        return file.readText(Charsets.UTF_8)
    }

    @Test fun mainActivityAlwaysExcludedFromRecentsWithHomeTaskFlags() {
        val manifest = readManifest()
        val mainTag = Regex("""<activity[^>]*android:name="\.MainActivity"[^>]*>""")
            .find(manifest)
            ?.value
            ?: error(".MainActivity declaration not found in AndroidManifest.xml")
        assertTrue(mainTag.contains("""android:excludeFromRecents="true""""))
        assertTrue(mainTag.contains("""android:stateNotNeeded="true""""))
        assertTrue(mainTag.contains("""android:clearTaskOnLaunch="true""""))
        assertTrue(mainTag.contains("""android:taskAffinity="app.flick.tv.home""""))
        assertFalse(mainTag.contains("""android:alwaysRetainTaskState="true""""))
    }

    @Test fun virtualAppHostActivityStaysInRecents() {
        val manifest = readManifest()
        val vappTag = Regex("""<activity[^>]*android:name="\.VirtualAppHostActivity"[^>]*>""")
            .find(manifest)
            ?.value
            ?: error(".VirtualAppHostActivity declaration not found in AndroidManifest.xml")
        assertFalse(vappTag.contains("""android:excludeFromRecents="true""""))
        assertTrue(vappTag.contains("""android:autoRemoveFromRecents="false""""))
        assertTrue(vappTag.contains("""android:maxRecents="25""""))
    }

    @Test fun allDedicatedVirtualAppStubsAndAliasTargetsDeclaredInManifest() {
        val manifest = readManifest()
        val declaredActivities = Regex("""<activity\s[^>]*android:name="([^"]+)"[^>]*>""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toSet()

        val seenAffinities = mutableSetOf<String>()
        VirtualAppIdentityCatalog.allEntries.forEach { entry ->
            val shortName = ".vapp.${entry.activityClass.simpleName}"
            val tag = Regex("""<activity\s[^>]*android:name="${Regex.escape(shortName)}"[^>]*/>""")
                .find(manifest)
                ?.value
                ?: error("Missing manifest declaration for $shortName")
            assertTrue("Missing launchMode=singleTask on $shortName", tag.contains("""android:launchMode="singleTask""""))
            assertTrue("Missing autoRemoveFromRecents=false on $shortName", tag.contains("""android:autoRemoveFromRecents="false""""))
            assertTrue("Missing android:icon on $shortName", tag.contains("""android:icon="@drawable/"""))
            val label = Regex("""android:label="([^"]+)"""").find(tag)?.groupValues?.get(1).orEmpty()
            assertTrue("Empty android:label on $shortName", label.isNotBlank())
            val affinity = Regex("""android:taskAffinity="([^"]+)"""").find(tag)?.groupValues?.get(1).orEmpty()
            assertTrue("Empty taskAffinity on $shortName", affinity.isNotBlank())
            assertTrue("Duplicate taskAffinity $affinity on $shortName", seenAffinities.add(affinity))
        }
        assertEquals(VirtualAppIdentityCatalog.allEntries.size, seenAffinities.size)

        val aliasTargets = Regex("""<activity-alias\s[^>]*android:targetActivity="([^"]+)"[^>]*>""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("Expected activity-aliases in manifest", aliasTargets.isNotEmpty())
        aliasTargets.forEach { target ->
            assertTrue("activity-alias target $target not declared as <activity>", target in declaredActivities)
        }
    }
}
