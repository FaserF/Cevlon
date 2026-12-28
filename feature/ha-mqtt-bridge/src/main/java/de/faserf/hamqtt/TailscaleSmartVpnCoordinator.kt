// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

enum class TailscaleVpnMode {
    DISCONNECTED,
    CONNECTED_NO_EXIT,
    EXIT_NODE,
}

data class TailscaleSmartVpnConfig(
    val domains: List<String> = emptyList(),
    val tailnetCooldownSec: Int = TailscaleSmartVpnCoordinator.DEFAULT_TAILNET_COOLDOWN_SEC,
    val exitNodePackages: List<String> = listOf(TailscaleSmartVpnCoordinator.DEFAULT_GEMINI_PACKAGE),
    val exitNodeName: String = "",
    val allowLanAccess: Boolean = true,
    val exitNodeCooldownSec: Int = TailscaleSmartVpnCoordinator.DEFAULT_EXIT_NODE_COOLDOWN_SEC,
)

data class TailscaleBroadcastCommand(
    val action: String,
    val exitNode: String? = null,
    val allowLanAccess: Boolean? = null,
)

/**
 * Zero-polling lease-arbitrated coordinator for built-in opt-in Tailscale Smart VPN automation:
 * - Tailnet domain rule (`preset_tailscale_ondemand_pwa`, away-only): connects VPN with no exit override.
 * - Exit-node app rule (`preset_tailscale_app_exit_node`, home + away): connects VPN with configured exit node.
 * Priority: `EXIT_NODE` > `CONNECTED_NO_EXIT` > `DISCONNECTED` (with cooldown debounce on downgrades).
 */
object TailscaleSmartVpnCoordinator {
    private const val TAG = "TailscaleSmartVpn"
    private const val PREFS_NAME = "faserf_automation_rules"
    private const val KEY_DOMAINS = "ts_smart_vpn_domains"
    private const val KEY_TAILNET_COOLDOWN = "ts_smart_vpn_tailnet_cooldown_sec"
    private const val KEY_PACKAGES = "ts_smart_vpn_exit_packages"
    private const val KEY_EXIT_NODE = "ts_smart_vpn_exit_node"
    private const val KEY_ALLOW_LAN = "ts_smart_vpn_allow_lan"
    private const val KEY_EXIT_COOLDOWN = "ts_smart_vpn_exit_cooldown_sec"

    const val RULE_ID_TAILSCALE_APP_EXIT_NODE = "preset_tailscale_app_exit_node"
    const val DEFAULT_GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val DEFAULT_TAILNET_COOLDOWN_SEC = 120
    const val DEFAULT_EXIT_NODE_COOLDOWN_SEC = 60

    const val TAILSCALE_PKG = "com.tailscale.ipn"
    const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
    const val TAILSCALE_AUTOMATION_ACTIVITY = "com.tailscale.ipn.AutomationActivity"
    const val ACTION_CONNECT = "com.tailscale.ipn.CONNECT_VPN"
    const val ACTION_DISCONNECT = "com.tailscale.ipn.DISCONNECT_VPN"
    const val ACTION_USE_EXIT_NODE = "com.tailscale.ipn.USE_EXIT_NODE"
    const val EXTRA_EXIT_NODE = "exitNode"
    const val EXTRA_ALLOW_LAN = "allowLanAccess"

    private val lock = Any()
    @Volatile private var tailnetLeaseActive: Boolean = false
    @Volatile private var exitNodeLeaseActive: Boolean = false
    @Volatile private var lastAppliedMode: TailscaleVpnMode? = null
    @Volatile private var lastAppliedExitNode: String = ""
    private var pendingTailnetDropJob: Job? = null
    private var pendingExitDropJob: Job? = null

    fun resolveTargetMode(
        tailnetActive: Boolean,
        exitNodeAppActive: Boolean,
        exitNodeName: String,
    ): TailscaleVpnMode = when {
        exitNodeAppActive && exitNodeName.isNotBlank() -> TailscaleVpnMode.EXIT_NODE
        exitNodeAppActive || tailnetActive -> TailscaleVpnMode.CONNECTED_NO_EXIT
        else -> TailscaleVpnMode.DISCONNECTED
    }

    fun matchesDomainPattern(urlOrDomain: String, patterns: List<String>): Boolean {
        val host = extractHost(urlOrDomain)
        if (host.isBlank() || patterns.isEmpty()) return false
        return patterns.any { raw ->
            val pat = raw.trim().lowercase(Locale.ROOT)
            if (pat.isBlank()) return@any false
            when {
                pat.startsWith("*.") -> {
                    val suffix = pat.removePrefix("*.")
                    host == suffix || host.endsWith(".$suffix")
                }
                pat.contains('*') -> {
                    val regex = pat.split('*').joinToString(".*") { Regex.escape(it) }.toRegex()
                    regex.matches(host)
                }
                else -> host == pat || host.endsWith(".$pat")
            }
        }
    }

    fun extractHost(urlOrDomain: String): String {
        val trimmed = urlOrDomain.trim().lowercase(Locale.ROOT)
        if (trimmed.isBlank()) return ""
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsedHost = runCatching { URI(withScheme).host }.getOrNull()
        if (!parsedHost.isNullOrBlank()) return parsedHost.trimEnd('.')
        return trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').trimEnd('.')
    }

    fun matchesExitNodePackage(packageName: String, packages: List<String>): Boolean {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        if (pkg.isBlank() || packages.isEmpty()) return false
        return packages.any { it.trim().equals(pkg, ignoreCase = true) }
    }

    fun buildCommandsForTransition(
        target: TailscaleVpnMode,
        exitNodeName: String,
        allowLanAccess: Boolean,
    ): List<TailscaleBroadcastCommand> = when (target) {
        TailscaleVpnMode.CONNECTED_NO_EXIT -> listOf(
            TailscaleBroadcastCommand(ACTION_CONNECT),
            TailscaleBroadcastCommand(ACTION_USE_EXIT_NODE, exitNode = ""),
        )
        TailscaleVpnMode.EXIT_NODE -> listOf(
            TailscaleBroadcastCommand(ACTION_CONNECT),
            TailscaleBroadcastCommand(
                ACTION_USE_EXIT_NODE,
                exitNode = exitNodeName.trim(),
                allowLanAccess = allowLanAccess,
            ),
        )
        TailscaleVpnMode.DISCONNECTED -> listOf(
            TailscaleBroadcastCommand(ACTION_USE_EXIT_NODE, exitNode = ""),
            TailscaleBroadcastCommand(ACTION_DISCONNECT),
        )
    }

    fun loadConfig(context: Context): TailscaleSmartVpnConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val domains = parseCsv(prefs.getString(KEY_DOMAINS, "").orEmpty())
        val rawPkgs = prefs.getString(KEY_PACKAGES, DEFAULT_GEMINI_PACKAGE).orEmpty()
        val pkgs = parseCsv(rawPkgs).ifEmpty { listOf(DEFAULT_GEMINI_PACKAGE) }
        return TailscaleSmartVpnConfig(
            domains = domains,
            tailnetCooldownSec = prefs.getInt(KEY_TAILNET_COOLDOWN, DEFAULT_TAILNET_COOLDOWN_SEC).coerceIn(10, 600),
            exitNodePackages = pkgs,
            exitNodeName = prefs.getString(KEY_EXIT_NODE, "").orEmpty().trim(),
            allowLanAccess = prefs.getBoolean(KEY_ALLOW_LAN, true),
            exitNodeCooldownSec = prefs.getInt(KEY_EXIT_COOLDOWN, DEFAULT_EXIT_NODE_COOLDOWN_SEC).coerceIn(10, 600),
        )
    }

    fun saveConfig(context: Context, config: TailscaleSmartVpnConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DOMAINS, config.domains.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(","))
            .putInt(KEY_TAILNET_COOLDOWN, config.tailnetCooldownSec.coerceIn(10, 600))
            .putString(KEY_PACKAGES, config.exitNodePackages.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(","))
            .putString(KEY_EXIT_NODE, config.exitNodeName.trim())
            .putBoolean(KEY_ALLOW_LAN, config.allowLanAccess)
            .putInt(KEY_EXIT_COOLDOWN, config.exitNodeCooldownSec.coerceIn(10, 600))
            .apply()
    }

    fun onUrlDomainObserved(
        context: Context,
        urlOrDomain: String,
        atHome: Boolean,
        scope: CoroutineScope,
        tailnetRuleEnabled: Boolean,
        configOverride: TailscaleSmartVpnConfig? = null,
        emitter: ((TailscaleBroadcastCommand) -> Unit)? = null,
    ) {
        if (!tailnetRuleEnabled || atHome) return
        val cfg = configOverride ?: loadConfig(context)
        if (!matchesDomainPattern(urlOrDomain, cfg.domains)) return
        val send: (TailscaleBroadcastCommand) -> Unit = emitter ?: { cmd -> sendBroadcastCommand(context, cmd) }
        val targetToApply: TailscaleVpnMode?
        synchronized(lock) {
            pendingTailnetDropJob?.cancel()
            pendingTailnetDropJob = null
            tailnetLeaseActive = true
            val desired = resolveTargetMode(tailnetLeaseActive, exitNodeLeaseActive, cfg.exitNodeName)
            targetToApply = if (shouldApply(desired, cfg.exitNodeName)) desired.also { markApplied(it, cfg.exitNodeName) } else null
        }
        targetToApply?.let { applyMode(it, cfg, send) }
        val cooldownMs = cfg.tailnetCooldownSec.coerceAtLeast(0) * 1_000L
        if (cooldownMs > 0L) {
            val job = scope.launch {
                delay(cooldownMs)
                val downgrade = synchronized(lock) {
                    pendingTailnetDropJob = null
                    tailnetLeaseActive = false
                    val desired = resolveTargetMode(tailnetLeaseActive, exitNodeLeaseActive, cfg.exitNodeName)
                    if (shouldApply(desired, cfg.exitNodeName)) desired.also { markApplied(it, cfg.exitNodeName) } else null
                }
                downgrade?.let { applyMode(it, cfg, send) }
            }
            synchronized(lock) { pendingTailnetDropJob = job }
        }
    }

    fun onForegroundPackageChanged(
        context: Context,
        packageName: String,
        scope: CoroutineScope,
        exitRuleEnabled: Boolean,
        configOverride: TailscaleSmartVpnConfig? = null,
        emitter: ((TailscaleBroadcastCommand) -> Unit)? = null,
    ) {
        if (!exitRuleEnabled) return
        if (packageName.isBlank() || packageName == TAILSCALE_PKG) return
        val cfg = configOverride ?: loadConfig(context)
        val send: (TailscaleBroadcastCommand) -> Unit = emitter ?: { cmd -> sendBroadcastCommand(context, cmd) }
        if (matchesExitNodePackage(packageName, cfg.exitNodePackages)) {
            val targetToApply: TailscaleVpnMode?
            synchronized(lock) {
                pendingExitDropJob?.cancel()
                pendingExitDropJob = null
                exitNodeLeaseActive = true
                val desired = resolveTargetMode(tailnetLeaseActive, exitNodeLeaseActive, cfg.exitNodeName)
                targetToApply = if (shouldApply(desired, cfg.exitNodeName)) desired.also { markApplied(it, cfg.exitNodeName) } else null
            }
            targetToApply?.let { applyMode(it, cfg, send) }
        } else {
            val shouldScheduleDrop: Boolean
            synchronized(lock) {
                shouldScheduleDrop = exitNodeLeaseActive && pendingExitDropJob?.isActive != true
            }
            if (!shouldScheduleDrop) return
            val cooldownMs = cfg.exitNodeCooldownSec.coerceAtLeast(0) * 1_000L
            if (cooldownMs == 0L) {
                val downgrade = synchronized(lock) {
                    pendingExitDropJob = null
                    exitNodeLeaseActive = false
                    val desired = resolveTargetMode(tailnetLeaseActive, exitNodeLeaseActive, cfg.exitNodeName)
                    if (shouldApply(desired, cfg.exitNodeName)) desired.also { markApplied(it, cfg.exitNodeName) } else null
                }
                downgrade?.let { applyMode(it, cfg, send) }
            } else {
                val job = scope.launch {
                    delay(cooldownMs)
                    val downgrade = synchronized(lock) {
                        pendingExitDropJob = null
                        exitNodeLeaseActive = false
                        val desired = resolveTargetMode(tailnetLeaseActive, exitNodeLeaseActive, cfg.exitNodeName)
                        if (shouldApply(desired, cfg.exitNodeName)) desired.also { markApplied(it, cfg.exitNodeName) } else null
                    }
                    downgrade?.let { applyMode(it, cfg, send) }
                }
                synchronized(lock) { pendingExitDropJob = job }
            }
        }
    }

    fun sendBroadcastCommand(context: Context, command: TailscaleBroadcastCommand): Boolean {
        val intent = Intent(command.action).apply {
            setClassName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            command.exitNode?.let { putExtra(EXTRA_EXIT_NODE, it) }
            command.allowLanAccess?.let { putExtra(EXTRA_ALLOW_LAN, it) }
        }
        val sent = runCatching {
            context.sendBroadcast(intent)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Tailscale broadcast failed for ${command.action}", err)
        }.isSuccess
        if (sent) return true
        if (command.action == ACTION_CONNECT || command.action == ACTION_DISCONNECT) {
            return runCatching {
                val fallback = Intent(command.action).apply {
                    setClassName(TAILSCALE_PKG, TAILSCALE_AUTOMATION_ACTIVITY)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
        return false
    }

    fun statusJson(context: Context): JSONObject {
        val cfg = loadConfig(context)
        return JSONObject()
            .put("mode", (lastAppliedMode ?: TailscaleVpnMode.DISCONNECTED).name.lowercase(Locale.ROOT))
            .put("tailnet_lease", tailnetLeaseActive)
            .put("exit_node_lease", exitNodeLeaseActive)
            .put("domains", JSONArray(cfg.domains))
            .put("packages", JSONArray(cfg.exitNodePackages))
            .put("exit_node", cfg.exitNodeName)
            .put("allow_lan", cfg.allowLanAccess)
            .put("tailnet_cooldown_sec", cfg.tailnetCooldownSec)
            .put("exit_node_cooldown_sec", cfg.exitNodeCooldownSec)
    }

    fun buildDefaultRules(): List<AutomationRule> = listOf(
        AutomationRule(
            id = RULE_ID_TAILSCALE_APP_EXIT_NODE,
            name = "Tailscale Exit Node for Selected Apps",
            description = "Connects Tailscale with a configured exit node whenever selected apps (default: Gemini) are open; clears exit node and disconnects after cooldown.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.ForegroundApp(listOf(DEFAULT_GEMINI_PACKAGE), exitCooldownSeconds = DEFAULT_EXIT_NODE_COOLDOWN_SEC)),
            actions = listOf(ActionSpec.TailscaleToggle(connect = true)),
            exitActions = listOf(ActionSpec.TailscaleToggle(connect = false)),
            tags = listOf("vpn", "tailscale", "exit-node", "gemini", "personal"),
        ),
    )

    internal fun resetForTests() {
        synchronized(lock) {
            pendingTailnetDropJob?.cancel()
            pendingExitDropJob?.cancel()
            pendingTailnetDropJob = null
            pendingExitDropJob = null
            tailnetLeaseActive = false
            exitNodeLeaseActive = false
            lastAppliedMode = null
            lastAppliedExitNode = ""
        }
    }

    private fun shouldApply(target: TailscaleVpnMode, exitNodeName: String): Boolean {
        if (lastAppliedMode != target) return true
        return target == TailscaleVpnMode.EXIT_NODE && !lastAppliedExitNode.equals(exitNodeName.trim(), ignoreCase = true)
    }

    private fun markApplied(target: TailscaleVpnMode, exitNodeName: String) {
        lastAppliedMode = target
        lastAppliedExitNode = if (target == TailscaleVpnMode.EXIT_NODE) exitNodeName.trim() else ""
    }

    private fun applyMode(
        target: TailscaleVpnMode,
        cfg: TailscaleSmartVpnConfig,
        emitter: (TailscaleBroadcastCommand) -> Unit,
    ) {
        val cmds = buildCommandsForTransition(target, cfg.exitNodeName, cfg.allowLanAccess)
        FaserfLogger.i(TAG, "Applying Tailscale mode=$target cmds=${cmds.map { "${it.action}(${it.exitNode.orEmpty()})" }}")
        cmds.forEach(emitter)
    }

    private fun parseCsv(raw: String): List<String> =
        raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}
