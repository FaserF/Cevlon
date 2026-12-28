// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TailscaleSmartVpnCoordinatorTest {
    private val fakeContext: Context = mockk(relaxed = true)

    @Before
    fun setUp() {
        TailscaleSmartVpnCoordinator.resetForTests()
    }

    @Test
    fun resolveTargetModePrioritizesExitNodeOverTailnet() {
        assertEquals(
            TailscaleVpnMode.DISCONNECTED,
            TailscaleSmartVpnCoordinator.resolveTargetMode(tailnetActive = false, exitNodeAppActive = false, exitNodeName = "us-exit"),
        )
        assertEquals(
            TailscaleVpnMode.CONNECTED_NO_EXIT,
            TailscaleSmartVpnCoordinator.resolveTargetMode(tailnetActive = true, exitNodeAppActive = false, exitNodeName = "us-exit"),
        )
        assertEquals(
            TailscaleVpnMode.EXIT_NODE,
            TailscaleSmartVpnCoordinator.resolveTargetMode(tailnetActive = false, exitNodeAppActive = true, exitNodeName = "us-exit"),
        )
        assertEquals(
            TailscaleVpnMode.EXIT_NODE,
            TailscaleSmartVpnCoordinator.resolveTargetMode(tailnetActive = true, exitNodeAppActive = true, exitNodeName = "us-exit"),
        )
        assertEquals(
            TailscaleVpnMode.CONNECTED_NO_EXIT,
            TailscaleSmartVpnCoordinator.resolveTargetMode(tailnetActive = false, exitNodeAppActive = true, exitNodeName = "  "),
        )
    }

    @Test
    fun matchesDomainPatternHandlesWildcardsAndUrls() {
        val patterns = listOf("*.tailnet.example.com", "home.internal")
        assertTrue(TailscaleSmartVpnCoordinator.matchesDomainPattern("https://ha.tailnet.example.com:8123/lovelace", patterns))
        assertTrue(TailscaleSmartVpnCoordinator.matchesDomainPattern("nas.tailnet.example.com", patterns))
        assertTrue(TailscaleSmartVpnCoordinator.matchesDomainPattern("http://home.internal/status", patterns))
        assertTrue(TailscaleSmartVpnCoordinator.matchesDomainPattern("SUB.HOME.INTERNAL", patterns))
        assertFalse(TailscaleSmartVpnCoordinator.matchesDomainPattern("https://example.org", patterns))
        assertFalse(TailscaleSmartVpnCoordinator.matchesDomainPattern("https://evil-tailnet.example.com", patterns))
        assertFalse(TailscaleSmartVpnCoordinator.matchesDomainPattern("", patterns))
        assertFalse(TailscaleSmartVpnCoordinator.matchesDomainPattern("https://ha.tailnet.example.com", emptyList()))
    }

    @Test
    fun buildCommandsClearsExitNodeWhenConnectingNoExitOrDisconnecting() {
        val noExit = TailscaleSmartVpnCoordinator.buildCommandsForTransition(TailscaleVpnMode.CONNECTED_NO_EXIT, "us-exit", true)
        assertEquals(
            listOf(
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_CONNECT),
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_USE_EXIT_NODE, exitNode = ""),
            ),
            noExit,
        )

        val exit = TailscaleSmartVpnCoordinator.buildCommandsForTransition(TailscaleVpnMode.EXIT_NODE, "us-exit", false)
        assertEquals(
            listOf(
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_CONNECT),
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_USE_EXIT_NODE, exitNode = "us-exit", allowLanAccess = false),
            ),
            exit,
        )

        val off = TailscaleSmartVpnCoordinator.buildCommandsForTransition(TailscaleVpnMode.DISCONNECTED, "us-exit", true)
        assertEquals(
            listOf(
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_USE_EXIT_NODE, exitNode = ""),
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_DISCONNECT),
            ),
            off,
        )
    }

    @Test
    fun tailnetRuleRespectsAtHomeGuardAndExitNodeRuleWorksAtHome() = runBlocking {
        val emitted = mutableListOf<TailscaleBroadcastCommand>()
        val cfg = TailscaleSmartVpnConfig(
            domains = listOf("*.tailnet.example.com"),
            tailnetCooldownSec = 0,
            exitNodePackages = listOf(TailscaleSmartVpnCoordinator.DEFAULT_GEMINI_PACKAGE),
            exitNodeName = "exit-us",
            allowLanAccess = true,
            exitNodeCooldownSec = 0,
        )

        // At home: tailnet domain MUST NOT trigger VPN
        TailscaleSmartVpnCoordinator.onUrlDomainObserved(
            fakeContext, "https://app.tailnet.example.com", atHome = true, scope = this,
            tailnetRuleEnabled = true, configOverride = cfg, emitter = { emitted.add(it) },
        )
        assertTrue(emitted.isEmpty())

        // At home: Gemini MUST still trigger exit node
        TailscaleSmartVpnCoordinator.onForegroundPackageChanged(
            fakeContext, TailscaleSmartVpnCoordinator.DEFAULT_GEMINI_PACKAGE, scope = this,
            exitRuleEnabled = true, configOverride = cfg, emitter = { emitted.add(it) },
        )
        assertEquals(
            listOf(
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_CONNECT),
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_USE_EXIT_NODE, exitNode = "exit-us", allowLanAccess = true),
            ),
            emitted,
        )
    }

    @Test
    fun leavingExitNodeAppWhileTailnetActiveDowngradesWithoutDisconnecting() = runBlocking {
        val emitted = mutableListOf<TailscaleBroadcastCommand>()
        val cfg = TailscaleSmartVpnConfig(
            domains = listOf("*.tailnet.example.com"),
            tailnetCooldownSec = 60,
            exitNodePackages = listOf(TailscaleSmartVpnCoordinator.DEFAULT_GEMINI_PACKAGE),
            exitNodeName = "exit-us",
            allowLanAccess = true,
            exitNodeCooldownSec = 0,
        )

        TailscaleSmartVpnCoordinator.onUrlDomainObserved(
            fakeContext, "https://ha.tailnet.example.com", atHome = false, scope = this,
            tailnetRuleEnabled = true, configOverride = cfg, emitter = { emitted.add(it) },
        )
        TailscaleSmartVpnCoordinator.onForegroundPackageChanged(
            fakeContext, TailscaleSmartVpnCoordinator.DEFAULT_GEMINI_PACKAGE, scope = this,
            exitRuleEnabled = true, configOverride = cfg, emitter = { emitted.add(it) },
        )
        emitted.clear()

        // Exit Gemini while tailnet lease is still active -> clear exit node, do NOT disconnect!
        TailscaleSmartVpnCoordinator.onForegroundPackageChanged(
            fakeContext, "com.android.chrome", scope = this,
            exitRuleEnabled = true, configOverride = cfg, emitter = { emitted.add(it) },
        )
        assertEquals(
            listOf(
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_CONNECT),
                TailscaleBroadcastCommand(TailscaleSmartVpnCoordinator.ACTION_USE_EXIT_NODE, exitNode = ""),
            ),
            emitted,
        )
        delay(20L)
        assertFalse(emitted.any { it.action == TailscaleSmartVpnCoordinator.ACTION_DISCONNECT })
    }

    @Test
    fun defaultRuleIsOptInAndTargetsGemini() {
        val rules = TailscaleSmartVpnCoordinator.buildDefaultRules()
        assertEquals(1, rules.size)
        val rule = rules.single()
        assertEquals(TailscaleSmartVpnCoordinator.RULE_ID_TAILSCALE_APP_EXIT_NODE, rule.id)
        assertFalse(rule.enabled)
        assertTrue(rule.isPreset)
    }
}
