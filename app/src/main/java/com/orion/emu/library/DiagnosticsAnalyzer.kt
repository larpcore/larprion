package com.orion.emu.library

/**
 * Pure-Kotlin rule-based analyzer that scans emulator, audio, graphics, translator, and Android
 * runtime logs to identify which Orion feature or mod is crashing or reporting errors, and
 * formats a compact paste-ready diagnostic report.
 */
object DiagnosticsAnalyzer {

    enum class IssueSeverity(val label: String, val rank: Int) {
        CRASH("Crash", 3),
        ERROR("Error", 2),
        WARN("Warning", 1),
    }

    data class FeatureIssue(
        val feature: String,
        val severity: IssueSeverity,
        val summary: String,
        val evidence: List<String>,
    )

    data class AnalysisInput(
        val status: String,
        val exitCode: Int? = null,
        val exitDescription: String = "",
        val appVersion: String = "",
        val deviceSummary: String = "",
        val startedAt: String = "",
        val ranLabel: String = "",
        val features: Map<String, String> = emptyMap(),
        val stack: String = "",
        val wineLines: List<String> = emptyList(),
        val componentLogs: Map<String, List<String>> = emptyMap(),
        val pulseLines: List<String> = emptyList(),
        val logcatLines: List<String> = emptyList(),
    )

    data class AnalysisResult(
        val issues: List<FeatureIssue>,
        val headline: String,
    )

    private class FeatureRule(
        val feature: String,
        val sourcePattern: Regex,
        val errorPattern: Regex,
        val crashPattern: Regex? = null,
        val ignorePattern: Regex? = null,
        val defaultSummary: String,
    )

    private val GENERAL_ERROR = Regex("(?i)\\b(error|err:|failed|failure|fatal|exception|denied|refused|timed out|timeout|unavailable|corrupt|invalid|abort|cannot|could not|unable to)\\b")
    private val GENERAL_CRASH = Regex("(?i)(FATAL EXCEPTION|Fatal signal|JNI DETECTED ERROR|FORTIFY:|OutOfMemoryError|SIGSEGV|SIGABRT|SIGILL|SIGBUS|Segmentation fault|Illegal instruction|Unhandled exception|Unhandled page fault)")
    private val WINE_FIXTURE_NOISE = Regex("(?i)^[0-9a-f]+:fixme:")
    private val HEALTHY_AUDIO_HB = Regex("(?i)(DirectAudio:\\s*hb:.*\\bxruns=0\\b|\\bxruns=0\\b(?!.*\\b(fail|failed|error|unable|unavailable|broken|timeout)\\b))")

    private val FEATURE_RULES = listOf(
        FeatureRule(
            feature = "App / Android Runtime",
            sourcePattern = Regex("(?i)(FATAL EXCEPTION|AndroidRuntime|JNI DETECTED ERROR|FORTIFY:|Fatal signal|OutOfMemoryError|Process .* has died|lowmemorykiller|ApplicationExitInfo|ANR in)"),
            errorPattern = Regex("(?i)(OutOfMemoryError|ANR in|Exception|Error)"),
            crashPattern = Regex("(?i)(FATAL EXCEPTION|Fatal signal|JNI DETECTED ERROR|FORTIFY:|OutOfMemoryError)"),
            defaultSummary = "App process crash, JNI fault, or memory kill",
        ),
        FeatureRule(
            feature = "DirectAudio",
            sourcePattern = Regex("(?i)(winedirectaudio|DirectAudioTap|DirectAudio|libaudiotap|audiotap|BANNER_AUDIO_DIRECT|ORION_AUDIO_TAP_SOCKET)"),
            errorPattern = Regex("(?i)(fail|error|unable|unavailable|could not|disconnect|xruns=[1-9]\\d*|\\bxrun\\b|underrun|timeout|broken|fallback)"),
            crashPattern = GENERAL_CRASH,
            ignorePattern = HEALTHY_AUDIO_HB,
            defaultSummary = "DirectAudio driver, AAudio stream, or audio tap error",
        ),
        FeatureRule(
            feature = "PulseAudio",
            sourcePattern = Regex("(?i)(PulseAudioComponent|pasink|PulseTap|pulseaudio|module-oboe-sink|module-aaudio-sink|pa_simple|pa_context|OboeSink|AudioStreamBuffered)"),
            // E: only as PulseAudio's own level marker: preceded by a letter it also matches the "pulse: " prefix added below
            errorPattern = Regex("(?i)((?<![A-Za-z])E:|fail|error|ECONNREFUSED|refused|unavailable|missing symbol|could not|timeout|xruns=[1-9]\\d*|\\bxrun\\b|died|cannot)"),
            crashPattern = GENERAL_CRASH,
            ignorePattern = HEALTHY_AUDIO_HB,
            defaultSummary = "PulseAudio daemon, Oboe sink, pasink, or recording tap error",
        ),
        FeatureRule(
            feature = "Frame Gen",
            sourcePattern = Regex("(?i)(FrameGen|ZeroFG|lsfg|Lossless\\.dll|winfg|wfg_engine|frame_gen|framegen_selftest|framegen_device)"),
            errorPattern = Regex("(?i)(fail|error|VK_ERROR_|unsupported|disabled|invalid|cannot|could not|timeout|fallback)"),
            crashPattern = GENERAL_CRASH,
            defaultSummary = "Frame generation (Orion FG / LSFG Native / WFG / Win-FG) error",
        ),
        FeatureRule(
            feature = "Graphics / Vulkan / DX",
            sourcePattern = Regex("(?i)(VK_ERROR_|adrenotools|dxvk|vkd3d|DXMALI|dxml|VulkanWrapper|GraphicsDriver|EGL_BAD_|GL_OUT_OF_MEMORY|err:d3d|err:vulkan|bcn_layer|MaliBridge|mld3d)"),
            errorPattern = Regex("(?i)(VK_ERROR_|EGL_BAD_|GL_OUT_OF_MEMORY|err:|fail|error|device lost|out of.*memory|unsupported|could not|cannot)"),
            crashPattern = GENERAL_CRASH,
            defaultSummary = "Graphics wrapper, Vulkan driver, DXVK, VKD3D, or DXML error",
        ),
        FeatureRule(
            feature = "Translator / CPU / Sync",
            sourcePattern = Regex("(?i)(box64|fexcore|FEX|force_ssbs|WineSync|ntsync|esync|fsync|eventfd|SIGSEGV|SIGILL|SIGABRT|Segmentation fault|Illegal instruction)"),
            errorPattern = Regex("(?i)(err|fail|error|ENOSPC|EPERM|denied|unhandled|missing|abort|fault|sig)"),
            crashPattern = Regex("(?i)(SIGSEGV|SIGILL|SIGABRT|SIGBUS|Segmentation fault|Illegal instruction|abort|unhandled.*signal)"),
            defaultSummary = "Box64, Box64EC, FEXCore, Force SSBS, or thread sync fault",
        ),
        FeatureRule(
            feature = "Direct Controller / Mic",
            sourcePattern = Regex("(?i)(fakeinput|libfakeinput|DirectController|MicrophoneComponent|AudioRecord|OrionMic|module-pipe-source|WinHandler)"),
            errorPattern = Regex("(?i)(fail|error|permission|denied|EEXIST|cannot|could not|no microphone pipe|broken)"),
            crashPattern = GENERAL_CRASH,
            defaultSummary = "Direct controller (fakeinput) or microphone capture error",
        ),
        FeatureRule(
            feature = "Wine / Guest Program",
            sourcePattern = Regex("(?i)(Unhandled page fault|Unhandled exception|err:seh:raise_exception|wine: could not load)"),
            errorPattern = Regex("(?i)(Unhandled page fault|Unhandled exception|err:seh:raise_exception|wine: could not load)"),
            crashPattern = Regex("(?i)(Unhandled page fault|Unhandled exception|status\\s+0xc0000|err:seh:raise_exception)"),
            ignorePattern = WINE_FIXTURE_NOISE,
            defaultSummary = "Wine or Windows guest program crash",
        ),
    )

    fun analyze(input: AnalysisInput): AnalysisResult {
        val allLines = buildList {
            if (input.stack.isNotBlank()) {
                input.stack.lineSequence().take(8).forEach { add("stack: $it") }
            }
            input.wineLines.forEach { add(it) }
            input.pulseLines.forEach { add("pulse: $it") }
            input.componentLogs.forEach { (name, lines) ->
                lines.forEach { add("$name: $it") }
            }
            input.logcatLines.forEach { add(it) }
        }

        val issues = ArrayList<FeatureIssue>()

        // Surface explicit process-level crash or kill status first when present.
        when (input.status) {
            "app-crash" -> issues += FeatureIssue(
                feature = "App / Android Runtime",
                severity = IssueSeverity.CRASH,
                summary = "Uncaught Java/Kotlin exception in Orion",
                evidence = input.stack.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(5).toList(),
            )
            "native-crash" -> issues += FeatureIssue(
                feature = "App / Native Crash",
                severity = IssueSeverity.CRASH,
                summary = "Native library crash (${input.exitDescription.ifBlank { "signal ${input.exitCode ?: "?"}" }})",
                evidence = listOfNotNull(
                    input.exitDescription.takeIf { it.isNotBlank() },
                    *allLines.filter { GENERAL_CRASH.containsMatchIn(it) }.take(4).toTypedArray(),
                ),
            )
            "oom" -> issues += FeatureIssue(
                feature = "Memory (OOM)",
                severity = IssueSeverity.CRASH,
                summary = "Android killed Orion for low memory",
                evidence = listOfNotNull(input.exitDescription.takeIf { it.isNotBlank() }),
            )
            "anr" -> issues += FeatureIssue(
                feature = "App / ANR",
                severity = IssueSeverity.CRASH,
                summary = "Orion stopped responding (ANR)",
                evidence = listOfNotNull(input.exitDescription.takeIf { it.isNotBlank() }),
            )
            "game-crash", "killed" -> issues += FeatureIssue(
                feature = "Wine / Guest Program",
                severity = IssueSeverity.ERROR,
                summary = "Guest session ended unexpectedly (${input.status}, exit=${input.exitCode ?: "?"})",
                evidence = allLines.filter { GENERAL_CRASH.containsMatchIn(it) || GENERAL_ERROR.containsMatchIn(it) }.takeLast(5),
            )
        }

        for (rule in FEATURE_RULES) {
            val matched = LinkedHashSet<String>()
            var topSeverity: IssueSeverity? = null
            for (raw in allLines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (rule.ignorePattern?.containsMatchIn(line) == true && !GENERAL_CRASH.containsMatchIn(line)) continue
                if (!rule.sourcePattern.containsMatchIn(line)) continue
                val isCrash = rule.crashPattern?.containsMatchIn(line) == true
                val isError = rule.errorPattern.containsMatchIn(line) || GENERAL_CRASH.containsMatchIn(line)
                if (!isCrash && !isError) continue

                val sev = if (isCrash) IssueSeverity.CRASH else IssueSeverity.ERROR
                if (topSeverity == null || sev.rank > topSeverity.rank) topSeverity = sev
                matched += line.take(240)
            }
            if (topSeverity != null && matched.isNotEmpty()) {
                val existingIdx = issues.indexOfFirst { it.feature == rule.feature }
                val evidenceList = matched.toList().takeLast(5)
                if (existingIdx >= 0) {
                    val prev = issues[existingIdx]
                    val merged = (prev.evidence + evidenceList).distinct().take(6)
                    val mergedSev = if (topSeverity.rank > prev.severity.rank) topSeverity else prev.severity
                    issues[existingIdx] = prev.copy(severity = mergedSev, evidence = merged)
                } else {
                    issues += FeatureIssue(
                        feature = rule.feature,
                        severity = topSeverity,
                        summary = rule.defaultSummary,
                        evidence = evidenceList,
                    )
                }
            }
        }

        val sorted = issues.sortedWith(compareByDescending<FeatureIssue> { it.severity.rank }.thenBy { it.feature })
        val headline = when {
            sorted.isEmpty() && input.status == "ok" -> "No errors detected"
            sorted.isEmpty() -> "Status: ${input.status} (no specific subsystem error matched)"
            else -> {
                val top = sorted.first()
                val rest = (sorted.size - 1).takeIf { it > 0 }?.let { " (+$it more)" }.orEmpty()
                "${top.severity.label}: ${top.feature}$rest"
            }
        }
        return AnalysisResult(sorted, headline)
    }

    /**
     * Formats a compact, clipboard-safe Markdown report ready to paste into chat/issues.
     * Kept within [maxChars] so Android's Binder clipboard transaction limit is never exceeded.
     */
    fun formatReport(
        input: AnalysisInput,
        analysis: AnalysisResult = analyze(input),
        maxChars: Int = 40_000,
        sanitize: (String) -> String = { Scrub.clean(it) },
    ): String {
        val sb = StringBuilder()
        sb.appendLine("### Orion Diagnostics Report")
        if (input.appVersion.isNotBlank()) sb.appendLine("- **Orion**: ${input.appVersion}")
        if (input.deviceSummary.isNotBlank()) sb.appendLine("- **Device**: ${input.deviceSummary}")
        if (input.startedAt.isNotBlank()) sb.appendLine("- **Started**: ${input.startedAt}${if (input.ranLabel.isNotBlank()) " (${input.ranLabel})" else ""}")
        sb.appendLine("- **Status**: ${input.status}${input.exitCode?.let { " (code $it)" }.orEmpty()}${if (input.exitDescription.isNotBlank()) " — ${sanitize(input.exitDescription)}" else ""}")
        sb.appendLine("- **Summary**: ${analysis.headline}")

        if (input.features.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("#### Active Features")
            input.features.forEach { (k, v) ->
                if (v.isNotBlank()) sb.appendLine("- **$k**: `${sanitize(v)}`")
            }
        }

        if (analysis.issues.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("#### Detected Feature Issues")
            for (issue in analysis.issues) {
                sb.appendLine("- **[${issue.severity.label}] ${issue.feature}**: ${issue.summary}")
                for (line in issue.evidence) {
                    sb.appendLine("  - `${sanitize(line)}`")
                }
            }
        }

        fun appendBlock(title: String, lines: List<String>, tailCount: Int) {
            if (lines.isEmpty() || sb.length >= maxChars - 512) return
            val slice = lines.takeLast(tailCount)
            sb.appendLine()
            sb.appendLine("#### $title (last ${slice.size} lines)")
            sb.appendLine("```text")
            for (line in slice) {
                val cleaned = sanitize(line)
                if (sb.length + cleaned.length + 16 >= maxChars) break
                sb.appendLine(cleaned)
            }
            sb.appendLine("```")
        }

        if (input.stack.isNotBlank()) {
            appendBlock("App Stack Trace", input.stack.lines().filter { it.isNotBlank() }, 40)
        }
        appendBlock("PulseAudio Log", input.pulseLines, 50)
        appendBlock("Wine / Guest Output", input.wineLines, 80)
        input.componentLogs.forEach { (name, lines) ->
            appendBlock("Component Log: $name", lines, 50)
        }
        appendBlock("Android Logcat", input.logcatLines, 100)

        val out = sb.toString()
        return if (out.length > maxChars) out.take(maxChars - 32) + "\n...(truncated)\n" else out
    }
}
