package io.github.hakunm.deepseekharness.shared.terminal

import kotlinx.serialization.Serializable

/**
 * Conversation-scoped terminal state shared across Android and future iOS clients.
 */
@Serializable
enum class TerminalControlKey(val label: String, val sequence: String) {
    ESC("Esc", "\u001B"),
    TAB("Tab", "\t"),
    CTRL_C("Ctrl+C", "\u0003"),
    CTRL_L("Clear", "clear"),
    UP("↑", "HISTORY_PREV"),
    DOWN("↓", "HISTORY_NEXT"),
    SLASH("/", "/"),
    DASH("-", "-"),
    PIPE("|", "|"),
}

@Serializable
enum class TerminalLineKind {
    COMMAND,
    STDOUT,
    STDERR,
    SYSTEM,
}

@Serializable
data class TerminalLine(
    val id: String,
    val kind: TerminalLineKind,
    val text: String,
    val timestampMillis: Long = 0L,
)

@Serializable
data class TerminalTab(
    val id: String,
    val title: String,
    val cwd: String,
    val remote: Boolean,
    val lines: List<TerminalLine> = emptyList(),
    val history: List<String> = emptyList(),
    val running: Boolean = false,
) {
    fun appendLine(line: TerminalLine, maxLines: Int = 400): TerminalTab =
        copy(lines = (lines + line).takeLast(maxLines))

    fun recordCommand(command: String, maxHistory: Int = 60): TerminalTab {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return this
        val next = (history.filterNot { it == trimmed } + trimmed).takeLast(maxHistory)
        return copy(history = next)
    }
}
