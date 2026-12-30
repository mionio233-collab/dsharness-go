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
        val base = File(context.filesDir, "local-workspaces").apply { mkdirs() }
        if (!workspaceName.isNullOrBlank()) File(base, workspaceName).apply { mkdirs() } else base
    }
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
        scope.launch {
            val (stdout, stderr, code) = withContext(Dispatchers.IO) {
                runLocalSandboxShell(cmd, sandboxRoot)
            }
            updateActiveTab { tab ->
                var next = tab
                stdout.lines().filter { it.isNotEmpty() }.take(120).forEach { line ->
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.STDOUT, line))
                }
                stderr.lines().filter { it.isNotEmpty() }.take(60).forEach { line ->
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.STDERR, line))
                }
                if (stdout.isBlank() && stderr.isBlank()) {
                    next = next.appendLine(TerminalLine(UUID.randomUUID().toString(), TerminalLineKind.SYSTEM, "(exit $code)"))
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
                    tabs = tabs + TerminalTab(
                        id = "tab-$nextNum",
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

private fun runLocalSandboxShell(command: String, workDir: File): Triple<String, String, Int> = runCatching {
    val process = ProcessBuilder("/system/bin/sh", "-c", command)
        .directory(workDir)
        .start()
    val finished = process.waitFor(8, TimeUnit.SECONDS)
    if (!finished) {
        process.destroyForcibly()
        return Triple("", "命令执行超过 8 秒已自动终止", 124)
    }
    val out = process.inputStream.bufferedReader().use { it.readText().take(16_384) }
    val err = process.errorStream.bufferedReader().use { it.readText().take(8_192) }
    Triple(out, err, process.exitValue())
}.getOrElse {
    Triple("", it.message ?: "无法执行命令", -1)
}
