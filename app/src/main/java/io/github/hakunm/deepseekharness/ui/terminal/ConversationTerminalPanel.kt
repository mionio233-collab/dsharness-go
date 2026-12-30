package io.github.hakunm.deepseekharness.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.shared.terminal.TerminalControlKey
import io.github.hakunm.deepseekharness.shared.terminal.TerminalLine
import io.github.hakunm.deepseekharness.shared.terminal.TerminalLineKind
import io.github.hakunm.deepseekharness.shared.terminal.TerminalTab
import io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Conversation-scoped multi-tab built-in terminal inspired by ccch1mneyyy/dsh-Go.
 * Supports local workspace sandbox commands on-device AND optional remote command dispatch
 * when paired to a desktop DSH host, complete with a mobile extended control-key bar.
 */
@Composable
internal fun ConversationTerminalPanel(
    workspaceName: String?,
    remoteConnected: Boolean,
    onSendRemoteCommand: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sandboxRoot = remember(context, workspaceName) {
        resolveTerminalWorkspaceRoot(context.filesDir, workspaceName)
    }
    var tabCwds by remember(sandboxRoot) { mutableStateOf(mapOf("tab-1" to sandboxRoot)) }
    var tabs by remember(workspaceName, remoteConnected) {
        mutableStateOf(
            listOf(
                TerminalTab(
                    id = "tab-1",
                    title = if (remoteConnected) "远端 · Shell" else "本机沙箱",
                    cwd = if (remoteConnected) "~/${workspaceName.orEmpty()}" else sandboxRoot.name,
                    remote = remoteConnected,
                    lines = listOf(
                        TerminalLine(
                            id = "welcome",
                            kind = TerminalLineKind.SYSTEM,
                            text = if (remoteConnected) {
                                "已关联当前远端会话。输入命令可转发至电脑端执行，或点击 + 新建本机沙箱终端。"
                            } else {
                                "DSHarness Go 本机沙箱终端（目录：${sandboxRoot.name}）。支持 ls / pwd / cat / find / env / echo 等常用命令。"
                            },
                        ),
                    ),
                ),
            ),
        )
    }
    var activeIndex by remember { mutableIntStateOf(0) }
    var commandInput by remember { mutableStateOf("") }
    var historyCursor by remember { mutableIntStateOf(-1) }

    val safeIndex = activeIndex.coerceIn(0, tabs.lastIndex)
    val currentTab = tabs[safeIndex]
    val listState = rememberLazyListState()

    LaunchedEffect(currentTab.lines.size, safeIndex) {
        if (currentTab.lines.isNotEmpty()) {
            listState.animateScrollToItem(currentTab.lines.lastIndex)
        }
    }

    fun updateActiveTab(transform: (TerminalTab) -> TerminalTab) {
        tabs = tabs.mapIndexed { idx, tab -> if (idx == safeIndex) transform(tab) else tab }
    }

    fun executeCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return
        historyCursor = -1
        commandInput = ""
        if (cmd == "clear") {
            updateActiveTab { it.copy(lines = emptyList()).recordCommand(cmd) }
            return
        }
        updateActiveTab {
            it.recordCommand(cmd)
                .appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.COMMAND, "$ $cmd"))
                .copy(running = true)
        }
        if (currentTab.remote && onSendRemoteCommand != null) {
            onSendRemoteCommand("请在当前工作区终端执行命令并回报输出：\n```sh\n$cmd\n```")
            updateActiveTab {
                it.appendLine(
                    TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.SYSTEM, "→ 已发送至当前会话执行，可在对话流查看实时输出"),
                ).copy(running = false)
            }
            return
        }
        val tabId = currentTab.id
        val currentWorkDir = tabCwds[tabId] ?: sandboxRoot
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runLocalSandboxCommand(cmd, sandboxRoot, currentWorkDir)
            }
            if (result.newWorkDir != null) {
                tabCwds = tabCwds + (tabId to result.newWorkDir)
            }
            updateActiveTab { tab ->
                var next = if (result.newWorkDir != null) {
                    val relCwd = result.newWorkDir.relativeTo(sandboxRoot).path.replace(File.separatorChar, '/')
                    tab.copy(cwd = if (relCwd.isBlank()) sandboxRoot.name else "${sandboxRoot.name}/$relCwd")
                } else {
                    tab
                }
                result.stdout.lines().filter { it.isNotEmpty() }.take(120).forEach { line ->
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.STDOUT, line))
                }
                result.stderr.lines().filter { it.isNotEmpty() }.take(60).forEach { line ->
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.STDERR, line))
                }
                if (result.stdout.isBlank() && result.stderr.isBlank() && result.newWorkDir == null) {
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.SYSTEM, "(exit ${result.exitCode})"))
                }
                next.copy(running = false)
            }
        }
    }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Multi-tab bar
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabs.forEachIndexed { idx, tab ->
                val selected = idx == safeIndex
                DswGlassButton(
                    onClick = { activeIndex = idx; historyCursor = -1 },
                    variant = if (selected) GlassVariant.TINTED else GlassVariant.CLEAR,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Icon(Icons.Outlined.Terminal, null, Modifier.size(13.dp))
                    Text(tab.title, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
            DswGlassButton(
                onClick = {
                    val nextNum = tabs.size + 1
                    val newId = "tab-$nextNum"
                    tabCwds = tabCwds + (newId to sandboxRoot)
                    tabs = tabs + TerminalTab(
                        id = newId,
                        title = "沙箱 #$nextNum",
                        cwd = sandboxRoot.name,
                        remote = false,
                        lines = listOf(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.SYSTEM, "新建本机沙箱标签：${sandboxRoot.name}")),
                    )
                    activeIndex = tabs.lastIndex
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Icon(Icons.Outlined.Add, stringResource(R.string.terminal_new_tab), Modifier.size(14.dp))
            }
            IconButton(
                onClick = { updateActiveTab { it.copy(lines = emptyList()) } },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(Icons.Outlined.DeleteSweep, "清空", Modifier.size(16.dp), tint = DswTheme.colors.labelSecondary)
            }
        }

        // Terminal output viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (DswTheme.colors.isLight) Color(0xF5111827) else Color(0xF5080D17)),
        ) {
            DswGlassSurface(
                modifier = Modifier.fillMaxSize(),
                tier = GlassTier.CARD,
                variant = GlassVariant.TINTED,
                cornerRadius = 16.dp,
                tintOverride = if (DswTheme.colors.isLight) Color(0xFF111827) else Color(0xFF080D17),
                contentColor = Color(0xFFE7F0FF),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(currentTab.lines, key = { it.id }) { line ->
                        val color = when (line.kind) {
                            TerminalLineKind.COMMAND -> Color(0xFF78B7FF)
                            TerminalLineKind.STDOUT -> Color(0xFFE7F0FF)
                            TerminalLineKind.STDERR -> Color(0xFFFF8A8A)
                            TerminalLineKind.SYSTEM -> Color(0xFF9FB3CE)
                        }
                        Text(
                            text = line.text,
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
        }

        // Extended control-key bar (Esc / Tab / Ctrl+C / Clear / Up / Down / Paste)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TerminalControlKey.entries.forEach { key ->
                DswGlassButton(
                    onClick = {
                        when (key) {
                            TerminalControlKey.CTRL_L -> executeCommand("clear")
                            TerminalControlKey.UP -> {
                                val hist = currentTab.history
                                if (hist.isNotEmpty()) {
                                    val nextIdx = if (historyCursor < 0) hist.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                                    historyCursor = nextIdx
                                    commandInput = hist[nextIdx]
                                }
                            }
                            TerminalControlKey.DOWN -> {
                                val hist = currentTab.history
                                if (hist.isNotEmpty() && historyCursor >= 0) {
                                    val nextIdx = historyCursor + 1
                                    if (nextIdx >= hist.size) {
                                        historyCursor = -1; commandInput = ""
                                    } else {
                                        historyCursor = nextIdx; commandInput = hist[nextIdx]
                                    }
                                }
                            }
                            TerminalControlKey.CTRL_C -> {
                                commandInput = ""
                                updateActiveTab {
                                    it.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.SYSTEM, "^C")).copy(running = false)
                                }
                            }
                            else -> commandInput += key.sequence
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                    cornerRadius = 10.dp,
                ) {
                    Text(key.label, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
            DswGlassButton(
                onClick = {
                    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val text = clip?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (text.isNotEmpty()) commandInput += text
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                cornerRadius = 10.dp,
            ) {
                Icon(Icons.Outlined.ContentPaste, "粘贴", Modifier.size(13.dp))
            }
        }

        // Command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DswTheme.colors.selectorFill)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DswGlassBadge(text = if (currentTab.remote) "远端" else "SH", contentColor = DswTheme.colors.accent)
            Box(Modifier.weight(1f)) {
                if (commandInput.isEmpty()) {
                    Text(
                        stringResource(R.string.terminal_input_hint),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = DswTheme.colors.labelTertiary,
                    )
                }
                BasicTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = DswTheme.colors.labelPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                    ),
                    cursorBrush = SolidColor(DswTheme.colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IconButton(
                onClick = { executeCommand(commandInput) },
                enabled = commandInput.isNotBlank() && !currentTab.running,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(16.dp), tint = DswTheme.colors.accent)
            }
        }
    }
}

internal data class SandboxCommandResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val newWorkDir: File? = null,
)

internal fun resolveTerminalWorkspaceRoot(filesDir: File, workspaceName: String?): File {
    val base = File(filesDir, "pocket").apply { mkdirs() }.canonicalFile
    val name = workspaceName?.trim().orEmpty()
    if (name.isEmpty() || name == "." || name == ".." || name.length > 40 ||
        name.endsWith('.') || name.endsWith(' ') ||
        name.any { it.code < 32 || it in "<>:\"/\\|?*" }
    ) {
        return base
    }
    return runCatching {
        val candidate = File(base, name)
        io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(base, candidate, name)
        candidate.apply { mkdirs() }.canonicalFile.takeIf { it.parentFile == base } ?: base
    }.getOrDefault(base)
}

internal fun tokenizeSandboxCommand(raw: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var quote: Char? = null
    var escaped = false
    for (ch in raw.trim()) {
        if (escaped) {
            cur.append(ch)
            escaped = false
            continue
        }
        if (ch == '\\' && quote != '\'') {
            escaped = true
            continue
        }
        if (quote != null) {
            if (ch == quote) quote = null else cur.append(ch)
        } else {
            when {
                ch == '\'' || ch == '"' -> quote = ch
                ch.isWhitespace() -> if (cur.isNotEmpty()) {
                    out += cur.toString()
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
        }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}

private fun resolveSandboxPath(sandboxRoot: File, workDir: File, rawPath: String): File {
    val root = sandboxRoot.canonicalFile
    val cleaned = rawPath.trim()
    val candidate = when {
        cleaned.isEmpty() || cleaned == "." -> workDir
        cleaned == "~" || cleaned == "/" -> root
        cleaned.startsWith("~/") -> File(root, cleaned.removePrefix("~/"))
        cleaned.startsWith("/") -> File(root, cleaned.trimStart('/'))
        else -> File(workDir, cleaned)
    }
    io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(root, candidate, rawPath)
    return candidate.canonicalFile
}

/**
 * Pure Kotlin in-process sandboxed terminal executor (mirrors iOS `LocalToolEngine.runTerminalCommand`).
 * Never invokes `/system/bin/sh` and enforces strict canonical + symlink containment inside [sandboxRoot].
 */
internal fun runLocalSandboxCommand(
    command: String,
    sandboxRoot: File,
    workDir: File = sandboxRoot,
): SandboxCommandResult = runCatching {
    val root = sandboxRoot.canonicalFile.apply { mkdirs() }
    val cwd = runCatching {
        io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(root, workDir)
        workDir.canonicalFile.takeIf { it.isDirectory } ?: root
    }.getOrDefault(root)

    val tokens = tokenizeSandboxCommand(command)
    if (tokens.isEmpty()) return SandboxCommandResult("", "", 0)
    val cmd = tokens.first()
    val args = tokens.drop(1)

    when (cmd) {
        "help" -> SandboxCommandResult(
            "内置沙箱支持命令：pwd, ls, cd, cat, head, tail, wc, find, grep, mkdir, touch, rm, echo, env, clear, help\n（所有路径均严格限制在当前工作区沙箱内，禁止执行任意系统 Shell）",
            "",
            0,
        )
        "pwd" -> {
            val rel = cwd.relativeTo(root).path.replace(File.separatorChar, '/')
            SandboxCommandResult(if (rel.isEmpty()) "/${root.name}" else "/${root.name}/$rel", "", 0)
        }
        "echo" -> SandboxCommandResult(args.joinToString(" "), "", 0)
        "env" -> {
            val rel = cwd.relativeTo(root).path.replace(File.separatorChar, '/')
            val pwdStr = if (rel.isEmpty()) "/${root.name}" else "/${root.name}/$rel"
            SandboxCommandResult("PWD=$pwdStr\nHOME=/${root.name}\nSHELL=dsh-sandbox", "", 0)
        }
        "cd" -> {
            val targetArg = args.firstOrNull().orEmpty().ifBlank { "~" }
            val target = resolveSandboxPath(root, cwd, targetArg)
            if (!target.isDirectory) return SandboxCommandResult("", "cd: not a directory: $targetArg", 1)
            SandboxCommandResult("", "", 0, newWorkDir = target)
        }
        "ls" -> {
            val showAll = args.any { it.startsWith("-") && 'a' in it }
            val longFmt = args.any { it.startsWith("-") && 'l' in it }
            val pathArg = args.firstOrNull { !it.startsWith("-") }.orEmpty()
            val dir = resolveSandboxPath(root, cwd, pathArg)
            if (!dir.exists()) return SandboxCommandResult("", "ls: no such file or directory: $pathArg", 1)
            if (dir.isFile) {
                val line = if (longFmt) "${dir.length()}B\t${dir.name}" else dir.name
                return SandboxCommandResult(line, "", 0)
            }
            val entries = dir.listFiles().orEmpty()
                .filter { showAll || !it.name.startsWith(".") }
                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            val out = entries.joinToString("\n") { f ->
                val label = if (f.isDirectory) "${f.name}/" else f.name
                if (longFmt) "${if (f.isDirectory) "dir" else "${f.length()}B"}\t$label" else label
            }.ifEmpty { "(empty)" }
            SandboxCommandResult(out, "", 0)
        }
        "cat", "head", "tail", "wc" -> {
            val pathArg = args.lastOrNull { !it.startsWith("-") }
                ?: return SandboxCommandResult("", "$cmd: missing file operand", 1)
            val file = resolveSandboxPath(root, cwd, pathArg)
            if (!file.isFile) return SandboxCommandResult("", "$cmd: no such file: $pathArg", 1)
            val maxBytes = 64 * 1024
            val bytes = file.inputStream().use { input ->
                val len = minOf(file.length().coerceAtLeast(0L), maxBytes.toLong()).toInt()
                val buf = ByteArray(len)
                var off = 0
                while (off < len) {
                    val r = input.read(buf, off, len - off)
                    if (r <= 0) break
                    off += r
                }
                if (off == buf.size) buf else buf.copyOf(off)
            }
            val text = String(bytes, Charsets.UTF_8)
            val lines = text.lines()
            val out = when (cmd) {
                "cat" -> text.take(16_384)
                "head" -> lines.take(20).joinToString("\n").take(16_384)
                "tail" -> lines.takeLast(20).joinToString("\n").take(16_384)
                else -> "${lines.size} lines, ${text.split(Regex("\\s+")).count { it.isNotEmpty() }} words, ${file.length()} bytes $pathArg"
            }
            SandboxCommandResult(out, "", 0)
        }
        "find" -> {
            val pathArg = args.firstOrNull { !it.startsWith("-") }.orEmpty()
            val nameIdx = args.indexOf("-name")
            val namePattern = if (nameIdx >= 0) args.getOrNull(nameIdx + 1) else null
            val start = resolveSandboxPath(root, cwd, pathArg)
            if (!start.exists()) return SandboxCommandResult("", "find: no such path: $pathArg", 1)
            val hits = mutableListOf<String>()
            fun walk(dir: File, depth: Int) {
                if (depth > 6 || hits.size >= 200) return
                for (child in dir.listFiles().orEmpty().sortedBy { it.name }) {
                    if (hits.size >= 200) return
                    val safe = runCatching {
                        io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(root, child)
                        true
                    }.getOrDefault(false)
                    if (!safe) continue
                    val rel = child.canonicalFile.relativeTo(root).path.replace(File.separatorChar, '/')
                    val matches = namePattern == null || child.name.contains(namePattern.replace("*", ""), ignoreCase = true)
                    if (matches) hits += if (child.isDirectory) "$rel/" else rel
                    if (child.isDirectory) walk(child, depth + 1)
                }
            }
            if (start.isDirectory) walk(start, 1) else hits += start.relativeTo(root).path.replace(File.separatorChar, '/')
            SandboxCommandResult(hits.joinToString("\n").ifEmpty { "(no matches)" }, "", 0)
        }
        "grep" -> {
            val nonFlags = args.filterNot { it.startsWith("-") }
            val query = nonFlags.firstOrNull() ?: return SandboxCommandResult("", "grep: missing pattern", 1)
            val targetArg = nonFlags.getOrNull(1).orEmpty()
            val target = resolveSandboxPath(root, cwd, targetArg)
            val hits = mutableListOf<String>()
            fun scanFile(f: File) {
                if (hits.size >= 80 || !f.isFile || f.length() > 512 * 1024L) return
                val rel = f.canonicalFile.relativeTo(root).path.replace(File.separatorChar, '/')
                runCatching {
                    f.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                        if (hits.size < 80 && line.contains(query, ignoreCase = true)) {
                            hits += "$rel:${idx + 1}: ${line.trim().take(140)}"
                        }
                    }
                }
            }
            fun scanDir(d: File, depth: Int) {
                if (depth > 5 || hits.size >= 80) return
                for (child in d.listFiles().orEmpty().sortedBy { it.name }) {
                    val safe = runCatching {
                        io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(root, child)
                        true
                    }.getOrDefault(false)
                    if (!safe) continue
                    if (child.isDirectory) scanDir(child, depth + 1) else scanFile(child)
                }
            }
            if (target.isDirectory) scanDir(target, 1) else scanFile(target)
            SandboxCommandResult(hits.joinToString("\n").ifEmpty { "(no matches)" }, "", 0)
        }
        "mkdir" -> {
            val pathArg = args.lastOrNull { !it.startsWith("-") }
                ?: return SandboxCommandResult("", "mkdir: missing operand", 1)
            val target = resolveSandboxPath(root, cwd, pathArg)
            if (target.exists() && target.isDirectory) return SandboxCommandResult("", "", 0)
            if (target.mkdirs()) SandboxCommandResult("created $pathArg", "", 0)
            else SandboxCommandResult("", "mkdir: failed to create $pathArg", 1)
        }
        "touch" -> {
            val pathArg = args.lastOrNull { !it.startsWith("-") }
                ?: return SandboxCommandResult("", "touch: missing file operand", 1)
            val candidate = if (pathArg.startsWith("/")) File(root, pathArg.trimStart('/')) else File(cwd, pathArg)
            io.github.hakunm.deepseekharness.local.NetworkSafety.assertContainedWithoutSymlinkEscape(root, candidate, pathArg)
            if (java.nio.file.Files.isSymbolicLink(candidate.toPath())) {
                return SandboxCommandResult("", "touch: refusing to write through symlink: $pathArg", 1)
            }
            candidate.parentFile?.mkdirs()
            if (!candidate.exists()) {
                io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(candidate, ByteArray(0))
            } else {
                candidate.setLastModified(System.currentTimeMillis())
            }
            SandboxCommandResult("", "", 0)
        }
        "rm" -> {
            val recursive = args.any { it.startsWith("-") && ('r' in it || 'R' in it) }
            val pathArg = args.lastOrNull { !it.startsWith("-") }
                ?: return SandboxCommandResult("", "rm: missing operand", 1)
            val target = resolveSandboxPath(root, cwd, pathArg)
            if (target == root) return SandboxCommandResult("", "rm: refusing to remove sandbox root", 1)
            if (!target.exists()) return SandboxCommandResult("", "rm: no such file: $pathArg", 1)
            val ok = if (target.isDirectory) {
                if (recursive) target.deleteRecursively() else target.delete()
            } else {
                target.delete()
            }
            if (ok) SandboxCommandResult("removed $pathArg", "", 0)
            else SandboxCommandResult("", "rm: failed to remove $pathArg (use -r for non-empty dir)", 1)
        }
        else -> SandboxCommandResult(
            "",
            "sandbox: 不支持的命令 \"$cmd\"。输入 help 查看允许的工作区沙箱命令。",
            127,
        )
    }
}.getOrElse {
    SandboxCommandResult("", it.message ?: "无法执行命令", 1)
}
