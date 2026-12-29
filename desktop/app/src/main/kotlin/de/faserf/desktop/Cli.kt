package de.faserf.desktop

import java.nio.file.Path

/**
 * Command-line arguments for Cevlon Desktop.
 *
 * A deep link (`cevlon://` or legacy `faserf-app://`) MUST be the final argument: nothing may
 * follow it, preventing a link containing quotes from injecting extra flags under Windows splitting.
 */
data class Cli(
    val mpvLog: Path? = null,
    val mpvOptions: Map<String, String> = emptyMap(),
    val link: String? = null,
    val minimized: Boolean = false,
    val headless: Boolean = false,
    val controlApiEnabled: Boolean = false,
    val controlApiPort: Int = 0,
    val dataDir: Path? = null,
    val ctlCommand: String? = null,
    val ctlArgsJson: String? = null,
    val tvOs: Boolean = false,
    val castOnly: Boolean = false,
    val forceOobe: Boolean = false,
    val fullscreen: Boolean = false,
    val uiModeOverride: String? = null,
    val bootstrapPath: Path? = null,
    val kioskBrowser: Path? = null,
) {
    class Error(message: String) : Exception(message)

    companion object {
        val SCHEME: String = DesktopProjectIdentity.uriScheme
        const val LEGACY_SCHEME = "faserf-app"

        val ACCEPTED_SCHEMES: List<String> = listOf(SCHEME, LEGACY_SCHEME).distinct()

        fun isAcceptedSchemeLink(arg: String): Boolean =
            ACCEPTED_SCHEMES.any { arg.startsWith("$it:", ignoreCase = true) }

        val USAGE: String = """
            usage: ${DesktopProjectIdentity.exeName} [--minimized] [--headless] [--tv-os] [--cast-only] [--oobe] [--fullscreen] [--ui-mode auto|tv|desktop] [--bootstrap <file>] [--kiosk-browser <path>] [--data-dir <dir>] [--control-api [port]] [--mpv-log <file>] [--mpv-opt <name>=<value>]... [<$SCHEME:// link>]
                   ${DesktopProjectIdentity.exeName} [--data-dir <dir>] ctl <cmd> [json]
              <$SCHEME:// link>
                            hand this deep link to the app once it runs (also accepts $LEGACY_SCHEME://); must be the last argument
              --minimized   start hidden in the system tray (used by Windows autostart)
              --headless    start background companion/MCP/control services without GUI (used by Windows Service)
              --tv-os       start in 10-ft TV OS mode (Google TV shell + LAN companion)
              --cast-only   start in fullscreen Chromecast-style Cast-Only ambient mode
              --oobe        force first-run Smart Setup (BT/Phone/HA pairing) wizard
              --fullscreen  open fullscreen borderless window
              --ui-mode     force UI surface mode (auto, tv, desktop)
              --bootstrap   one-time JSON bootstrap config (Hub URL, HA MQTT/REST, preset)
              --kiosk-browser path to Chromium/Chrome binary for hybrid web app kiosk
              --data-dir    override profile data directory (isolated profile for tests)
              --control-api enable localhost-only Control API on optional TCP port (0 = auto)
              ctl <cmd>     send a control command to the running instance and print JSON response
              --mpv-log     write mpv's debug log (links redacted) to this file
              --mpv-opt     extra mpv option, repeatable (e.g. mute=yes)
        """.trimIndent()

        fun parse(
            args: Array<String>,
            extraOption: (name: String, value: () -> String) -> Boolean = { _, _ -> false },
        ): Cli {
            var mpvLog: Path? = null
            val mpvOptions = linkedMapOf<String, String>()
            var link: String? = null
            var minimized = false
            var headless = false
            var controlApiEnabled = false
            var controlApiPort = 0
            var dataDir: Path? = null
            var ctlCommand: String? = null
            var ctlArgsJson: String? = null
            var tvOs = false
            var castOnly = false
            var forceOobe = false
            var fullscreen = false
            var uiModeOverride: String? = null
            var bootstrapPath: Path? = null
            var kioskBrowser: Path? = null
            var i = 0
            fun value(name: String): String = args.getOrNull(++i) ?: throw Error("$name needs a value")
            while (i < args.size) {
                if (link != null) throw Error("nothing may follow the $SCHEME:// link, got '${args[i]}'")
                when (val arg = args[i]) {
                    "--minimized" -> minimized = true
                    "--headless" -> headless = true
                    "--tv-os" -> {
                        tvOs = true
                        fullscreen = true
                    }
                    "--cast-only" -> {
                        castOnly = true
                        tvOs = true
                        fullscreen = true
                    }
                    "--oobe" -> forceOobe = true
                    "--fullscreen" -> fullscreen = true
                    "--ui-mode" -> uiModeOverride = value(arg).lowercase()
                    "--bootstrap" -> bootstrapPath = Path.of(value(arg))
                    "--kiosk-browser" -> kioskBrowser = Path.of(value(arg))
                    "--data-dir" -> dataDir = Path.of(value(arg))
                    else -> when {
                        arg.startsWith("--ui-mode=") -> uiModeOverride = arg.substringAfter('=').lowercase()
                        arg.startsWith("--bootstrap=") -> bootstrapPath = Path.of(arg.substringAfter('='))
                        arg.startsWith("--kiosk-browser=") -> kioskBrowser = Path.of(arg.substringAfter('='))
                        arg == "--control-api" -> {
                            controlApiEnabled = true
                            val next = args.getOrNull(i + 1)
                            val parsedPort = next?.toIntOrNull()
                            if (parsedPort != null && parsedPort in 0..65535) {
                                controlApiPort = parsedPort
                                i++
                            }
                        }
                        arg == "ctl" -> {
                            if (ctlCommand != null) throw Error("duplicate 'ctl' subcommand")
                            ctlCommand = value("ctl")
                            val maybeJson = args.getOrNull(i + 1)
                            if (maybeJson != null && !maybeJson.startsWith("--") && !isAcceptedSchemeLink(maybeJson)) {
                                ctlArgsJson = maybeJson
                                i++
                            }
                        }
                        arg == "--mpv-log" -> mpvLog = Path.of(value(arg))
                        arg == "--mpv-opt" -> {
                            val kv = value(arg)
                            val eq = kv.indexOf('=')
                            if (eq <= 0) throw Error("$arg needs <name>=<value>, got '$kv'")
                            mpvOptions[kv.substring(0, eq)] = kv.substring(eq + 1)
                        }
                        extraOption(arg) { value(arg) } -> Unit
                        isAcceptedSchemeLink(arg) -> link = arg
                        else -> throw Error("unknown argument '$arg'")
                    }
                }
                i++
            }
            return Cli(
                mpvLog = mpvLog,
                mpvOptions = mpvOptions,
                link = link,
                minimized = minimized,
                headless = headless,
                controlApiEnabled = controlApiEnabled,
                controlApiPort = controlApiPort,
                dataDir = dataDir,
                ctlCommand = ctlCommand,
                ctlArgsJson = ctlArgsJson,
                tvOs = tvOs,
                castOnly = castOnly,
                forceOobe = forceOobe,
                fullscreen = fullscreen,
                uiModeOverride = uiModeOverride,
                bootstrapPath = bootstrapPath,
                kioskBrowser = kioskBrowser,
            )
        }
    }
}
