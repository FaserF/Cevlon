package de.faserf.cinema.engine.mpv

/** Shared mpv option defaults and HTTP header formatting helpers. */
object MpvOptions {
    val COMMON_OPTIONS: Map<String, String> = linkedMapOf(
        "tls-verify" to "yes",
        "keep-open" to "yes",
        "idle" to "yes",
        "force-window" to "no",
        "audio-pitch-correction" to "yes",
        "sub-auto" to "no",
        "sub-visibility" to "yes",
        "demuxer-seekable-cache" to "yes",
    )

    /**
     * Formats HTTP headers using mpv's exact `%<utf8ByteLen>%<value>` string-list framing
     * so headers containing commas (e.g. Jellyfin `Authorization: MediaBrowser ...`) are
     * never split by libmpv's `OPT_STRINGLIST` parser.
     */
    fun formatHeaders(headers: Map<String, String>): String =
        headers.entries
            .filter { (key, _) -> key.isNotBlank() }
            .joinToString(",") { (key, value) ->
                val raw = "${key.trim()}: ${value.trim()}"
                if (raw.contains(',') || raw.contains('%') || raw.contains('"')) {
                    "%${raw.toByteArray(Charsets.UTF_8).size}%$raw"
                } else {
                    raw
                }
            }

    /** Returns clean `"Key: Value"` entries safe for `change-list http-header-fields append`. */
    fun headerEntries(headers: Map<String, String>): List<String> =
        headers.entries
            .filter { (key, _) -> key.isNotBlank() }
            .map { (key, value) -> "${key.trim()}: ${value.trim()}" }

    fun applyAndroidStartupDefaults(
        options: MutableMap<String, String>,
        tv: Boolean,
        tlsCaFile: String?,
        shaderCacheDir: String?,
    ) {
        options.putAll(COMMON_OPTIONS)
        options["vo"] = "mediacodec,gpu"
        options["hwdec"] = "mediacodec,mediacodec-copy,no"
        options["ao"] = "audiotrack"
        options["vd-lavc-film-grain"] = "cpu"
        options["sub-use-margins"] = if (tv) "yes" else "no"
        options["osd-level"] = "0"
        if (!tlsCaFile.isNullOrBlank()) {
            options["tls-ca-file"] = tlsCaFile
        }
        if (!shaderCacheDir.isNullOrBlank()) {
            options["gpu-shader-cache-dir"] = shaderCacheDir
        }
    }

    fun cacheOptions(budget: DemuxerBudget): Map<String, String> = mapOf(
        "demuxer-max-bytes" to budget.maxBytes.toString(),
        "demuxer-max-back-bytes" to budget.maxBackBytes.toString(),
    )
}
