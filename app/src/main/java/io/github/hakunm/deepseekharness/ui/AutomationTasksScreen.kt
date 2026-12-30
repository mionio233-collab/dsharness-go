package io.github.hakunm.deepseekharness.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.automation.*
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSearchBar
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.DswGlassTabs
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@Composable
internal fun AutomationTasksScreen(local: LocalModeController, onBack: () -> Unit, onOpenChat: () -> Unit) {
    val colors = DswTheme.colors
    val context = LocalContext.current
    val store = remember { AutomationStore.get(context) }
    val scheduler = remember { AutomationScheduler(context) }
    val state by store.state.collectAsState()
    val english = !io.github.hakunm.deepseekharness.AppLocale.isChinese(context)
    fun text(en: String, zh: String) = resolveAutomationText(context, en, zh)
    var filter by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AutomationTask?>(null) }
    var historyId by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<AutomationTask?>(null) }
    var notice by remember { mutableStateOf("") }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice = if (granted) text("Result notifications enabled", "已启用结果通知") else text("Runs remain available in history", "仍可在执行记录中查看结果")
    }
    BackHandler { if (editing != null) editing = null else if (historyId != null) historyId = null else onBack() }
    val editor = editing
    if (editor != null) {
        AutomationEditor(editor, local, english, onCancel = { editing = null }, onSave = { task ->
            runCatching { validateTask(task); store.save(task); scheduler.schedule(task) }
                .onSuccess { editing = null; notice = text("Task saved", "任务已保存") }
                .onFailure { notice = it.message.orEmpty() }
        }, notice = notice)
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Liquid Glass Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DswGlassIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = text("Back", "返回"),
                onClick = { if (historyId != null) historyId = null else onBack() },
            )
            Text(
                text = if (historyId != null) text("Run history", "执行记录") else text("Automations", "自动化任务"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            if (historyId == null) {
                DswGlassButton(
                    variant = GlassVariant.TINTED,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    onClick = {
                        notice = ""
                        editing = AutomationTask(
                            title = "",
                            prompt = "",
                            providerId = local.provider?.id.orEmpty(),
                            model = local.model.orEmpty(),
                            workspace = local.activeWorkspace,
                            permission = local.permission.name,
                        )
                    },
                ) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                    Text(text("New", "新建"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (historyId == null) {
            // Traveling Glass Tabs
            DswGlassTabs(
                options = listOf(text("All", "全部"), text("Enabled", "已启用"), text("Ended", "已结束")),
                selectedIndex = filter,
                onSelect = { filter = it },
            )

            // Frosted Pill Search Capsule
            DswGlassSearchBar(
                query = search,
                onQueryChange = { search = it },
                placeholder = text("Search automations", "搜索自动化任务"),
            )

            // Grouped Liquid Glass Quick Actions Card
            DswGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                tier = GlassTier.CARD,
                cornerRadius = 20.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { historyId = "*" }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.History, null, modifier = Modifier.size(18.dp), tint = colors.accent)
                        }
                        Text(
                            text = text("All run history", "全部执行记录"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.labelPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.runs.isNotEmpty()) {
                            Text(
                                "${state.runs.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.labelSecondary,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = colors.labelCaption,
                        )
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 60.dp, end = 14.dp),
                            thickness = 0.6.dp,
                            color = colors.borderL3,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF10B981).copy(alpha = if (colors.isLight) 0.14f else 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Notifications, null, modifier = Modifier.size(18.dp), tint = Color(0xFF10B981))
                            }
                            Text(
                                text = text("Enable result notifications", "启用结果通知"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = colors.labelPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = colors.labelCaption,
                            )
                        }
                    }
                }
            }

            Text(
                text = text(
                    "Runs on this phone. Scheduled times are approximate; Android may delay work.",
                    "在本机后台执行。计划时间为近似值，Android 可能延迟执行。",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.labelCaption,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        store.loadError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall, color = colors.accent)

        if (historyId != null) {
            val runs = state.runs.filter { historyId == "*" || it.taskId == historyId }.sortedByDescending { it.startedAt }
            if (runs.isEmpty()) {
                DswGlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    tier = GlassTier.CARD,
                    cornerRadius = 22.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.History, null, modifier = Modifier.size(24.dp), tint = colors.accent)
                        }
                        Text(text("No runs yet", "暂无执行记录"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                    }
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(runs, key = { it.id }) { run ->
                    DswGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(run.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                            Text("${run.status} · ${formatAutomationTime(run.startedAt)}", style = MaterialTheme.typography.labelMedium, color = colors.accent)
                            Text("${run.model} · ${run.workspace ?: text("Sandbox", "沙箱")}", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            if (run.detail.isNotBlank()) Text(run.detail, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            val preview = run.messages.lastOrNull { it.role == "assistant" }?.content.orEmpty().take(240)
                            if (preview.isNotBlank()) Text(preview, style = MaterialTheme.typography.bodySmall, color = colors.labelPrimary)
                            DswGlassButton(
                                enabled = !local.busy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                                onClick = {
                                    if (local.openAutomationRun(run)) onOpenChat()
                                    else notice = text("Unable to open this run while chat is busy", "当前会话正在执行，暂时无法打开")
                                },
                            ) { Text(text("Open conversation", "打开会话"), fontSize = 13.sp) }
                        }
                    }
                }
            }
        } else {
            val tasks = state.tasks.filter {
                (filter == 0 || (filter == 1 && it.enabled) || (filter == 2 && !it.enabled)) &&
                    (it.title.contains(search, true) || it.prompt.contains(search, true))
            }
            if (tasks.isEmpty()) {
                DswGlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    tier = GlassTier.CARD,
                    cornerRadius = 22.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 34.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                                tint = colors.accent,
                            )
                        }
                        Text(
                            text = text("No automations", "暂无自动化任务"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.labelPrimary,
                        )
                        Text(
                            text = text(
                                "Create a task with your own instructions and schedule.",
                                "新建任务，填写指令并设置执行计划。",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary,
                        )
                    }
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(tasks, key = { it.id }) { task ->
                    val running = state.runs.any { it.taskId == task.id && it.status == RunStatus.Running }
                    DswGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable {
                                if (local.openAutomationTask(task)) onOpenChat()
                                else notice = text("Unable to open while chat is busy", "当前会话正在执行，暂时无法打开")
                            },
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = task.enabled,
                                    enabled = task.providerId.isNotBlank(),
                                    onCheckedChange = { enabled ->
                                        val updated = task.copy(enabled = enabled, revision = UUID.randomUUID().toString())
                                        runCatching {
                                            store.save(updated); scheduler.cancel(task.id)
                                            if (enabled) scheduler.schedule(updated)
                                        }.onFailure { notice = it.message.orEmpty() }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = colors.accent,
                                    ),
                                )
                            }
                            Text(task.prompt, maxLines = 3, style = MaterialTheme.typography.bodyMedium, color = colors.labelSecondary)
                            Text(
                                "${task.model.ifBlank { text("Model unbound — edit task", "未绑定模型，请编辑") }} · ${task.workspace ?: text("Sandbox", "沙箱")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.labelCaption,
                            )
                            Text(
                                when (task.schedule) {
                                    TaskSchedule.Manual -> text("Manual", "手动运行")
                                    TaskSchedule.Once -> text("Once, no earlier than ", "单次，不早于 ") + formatAutomationTime(task.firstRunAt)
                                    TaskSchedule.Interval -> context.getString(io.github.hakunm.deepseekharness.R.string.auto_ui_23_every_task_intervalminutes_minutes, task.intervalMinutes)
                                    TaskSchedule.Daily -> text("Daily", "每天") + " ${task.wallTime} · ${task.timeZone}"
                                    TaskSchedule.Weekly -> text("Weekly", "每周") + " ${task.weekdays.sorted().joinToString()} · ${task.wallTime} · ${task.timeZone}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(enabled = !running && task.providerId.isNotBlank(), onClick = {
                                    runCatching { scheduler.runNow(task) }.onSuccess { notice = text("Run queued; waiting for Android and network", "已排队，等待 Android 调度和网络") }
                                        .onFailure { notice = it.message.orEmpty() }
                                }) { Text(if (running) text("Running", "执行中") else text("Run", "运行")) }
                                TextButton(onClick = { historyId = task.id }) { Text(text("History", "记录")) }
                                TextButton(onClick = { notice = ""; editing = task }) { Text(text("Edit", "编辑")) }
                                TextButton(onClick = { deleting = task }) { Text(text("Delete", "删除"), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { task -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text(text("Delete automation?", "删除自动化任务？")) },
        text = { Text(text("Stops queued/running work. Run history and workspace files are retained.", "取消排队和执行中的任务，保留执行记录和工作区文件。")) },
        confirmButton = { TextButton(onClick = { store.delete(task.id); scheduler.cancel(task.id); deleting = null }) { Text(text("Delete", "删除"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(text("Cancel", "取消")) } }) }
}

@Composable
private fun AutomationEditor(initial: AutomationTask, local: LocalModeController, english: Boolean,
    onCancel: () -> Unit, onSave: (AutomationTask) -> Unit, notice: String) {
    val colors = DswTheme.colors
    val context = LocalContext.current
    fun text(en: String, zh: String) = resolveAutomationText(context, en, zh)
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var prompt by remember(initial.id) { mutableStateOf(initial.prompt) }
    var providerId by remember(initial.id) { mutableStateOf(initial.providerId) }
    var model by remember(initial.id) { mutableStateOf(initial.model) }
    var workspace by remember(initial.id) { mutableStateOf(initial.workspace) }
    var schedule by remember(initial.id) { mutableStateOf(initial.schedule) }
    var minutes by remember(initial.id) { mutableStateOf(initial.intervalMinutes.toString()) }
    var delay by remember(initial.id) { mutableStateOf(((initial.firstRunAt - System.currentTimeMillis()).coerceAtLeast(0) / 60_000).toString()) }
    var write by remember(initial.id) { mutableStateOf(initial.allowWrite) }
    var network by remember(initial.id) { mutableStateOf(initial.allowNetwork) }
    var image by remember(initial.id) { mutableStateOf(initial.allowImageGeneration) }
    var wallTime by remember(initial.id) { mutableStateOf(initial.wallTime) }
    var timeZone by remember(initial.id) { mutableStateOf(initial.timeZone) }
    var weekdays by remember(initial.id) { mutableStateOf(initial.weekdays) }
    var modelsOpen by remember { mutableStateOf(false) }
    var workspacesOpen by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DswGlassIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = text("Cancel", "取消"),
                onClick = onCancel,
            )
            Text(text("Automation", "新建自动化任务"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
        }
        DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 20.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(text("Name", "名称")) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(prompt, { prompt = it }, label = { Text(text("Instructions", "执行指令")) }, shape = RoundedCornerShape(14.dp), minLines = 4, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        DswGlassButton(onClick = { local.reload(); modelsOpen = true }) {
                            Text(text("Model: ", "模型：") + model.ifBlank { text("Select", "选择") }, fontSize = 13.sp)
                        }
                        DropdownMenu(modelsOpen, onDismissRequest = { modelsOpen = false }) {
                            local.selectableModels().forEach { (provider, name) -> DropdownMenuItem(text = { Text("${provider.name} · $name") }, onClick = {
                                providerId = provider.id; model = name; modelsOpen = false
                            }) }
                        }
                    }
                    Box {
                        DswGlassButton(onClick = { local.refreshWorkspaces(); workspacesOpen = true }) {
                            Text(text("Workspace: ", "工作区：") + (workspace ?: text("Sandbox", "沙箱")), fontSize = 13.sp)
                        }
                        DropdownMenu(workspacesOpen, onDismissRequest = { workspacesOpen = false }) {
                            DropdownMenuItem(text = { Text(text("Sandbox", "沙箱")) }, onClick = { workspace = null; workspacesOpen = false })
                            local.workspaces.forEach { name -> DropdownMenuItem(text = { Text(name) }, onClick = { workspace = name; workspacesOpen = false }) }
                        }
                    }
                }
            }
        }
        DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 20.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(text("Schedule", "执行计划"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TaskSchedule.entries.forEach { value ->
                        val selected = schedule == value
                        DswGlassSurface(
                            modifier = Modifier.clip(CircleShape).clickable { schedule = value },
                            tier = GlassTier.PILL,
                            variant = if (selected) GlassVariant.TINTED else GlassVariant.CLEAR,
                            cornerRadius = 100.dp,
                            tintOverride = if (selected) colors.accent else null,
                            contentColor = if (selected) Color.White else colors.labelPrimary,
                        ) {
                            Text(
                                text = when (value) {
                                    TaskSchedule.Manual -> text("Manual", "手动")
                                    TaskSchedule.Once -> text("Once", "单次")
                                    TaskSchedule.Interval -> text("Repeat", "重复")
                                    TaskSchedule.Daily -> text("Daily", "每天")
                                    TaskSchedule.Weekly -> text("Weekly", "每周")
                                },
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                if (schedule.isCalendar) {
                    OutlinedTextField(wallTime, { wallTime = it }, label = { Text(text("Wall-clock time (HH:mm)", "当地时间（HH:mm）")) }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(timeZone, { timeZone = it }, label = { Text(text("Timezone (e.g. Asia/Shanghai)", "时区（例如 Asia/Shanghai）")) }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (schedule == TaskSchedule.Weekly) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..7).forEach { day ->
                            FilterChip(selected = day in weekdays, onClick = {
                                weekdays = if (day in weekdays) weekdays - day else weekdays + day
                            }, label = { Text(java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.SHORT,
                                if (english) java.util.Locale.ENGLISH else java.util.Locale.CHINESE)) })
                        }
                    }
                    Text(text("Stored timezone stays fixed when travelling. Missed days are skipped; DST gaps shift forward and overlaps run once at the earlier offset.",
                        "使用保存的时区，不随旅行变更。跳过错过的日期；夏令时缺失时间向后顺延，重复时间仅在较早偏移执行一次。"), style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                }
                if (schedule == TaskSchedule.Once || schedule == TaskSchedule.Interval) OutlinedTextField(delay, { delay = it.filter(Char::isDigit).take(6) },
                    label = { Text(text("First run delay (minutes)", "首次执行延迟（分钟）")) }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                if (schedule == TaskSchedule.Interval) OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(6) },
                    label = { Text(text("Repeat interval (minimum 15 minutes)", "重复间隔（至少 15 分钟）")) }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(text("Android may delay scheduled runs for network, battery restrictions or Doze. Force-stopped apps cannot run until reopened.",
                    "网络、电池限制或休眠可能导致计划延迟。强行停止应用后，需要重新打开才能继续。"), style = MaterialTheme.typography.bodySmall, color = colors.labelCaption)
            }
        }
        DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 20.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(write, { write = it }, enabled = local.permission.allows("write_file"))
                    Text(text("Authorize unattended workspace writes", "授权无人值守写入工作区"), style = MaterialTheme.typography.bodyMedium, color = colors.labelPrimary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(network, { network = it }, enabled = local.permission.allows("http_get"))
                    Text(text("Authorize unattended HTTP GET", "授权无人值守 HTTP GET"), style = MaterialTheme.typography.bodyMedium, color = colors.labelPrimary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(image, { image = it }, enabled = local.permission.allows(io.github.hakunm.deepseekharness.local.LocalTaskScope.imageTool))
                    Text(text("Authorize unattended image generation (provider imageModel required)", "授权无人值守生图（需配置供应商生图模型）"), style = MaterialTheme.typography.bodyMedium, color = colors.labelPrimary)
                }
                Text(text("Uses current tool permission as an upper limit. No phone control or interactive approvals. Changes apply to future runs.",
                    "以当前工具权限为上限。后台不提供手机控制或交互审批。编辑后应用于后续执行。"), style = MaterialTheme.typography.bodySmall, color = colors.labelCaption, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        DswGlassButton(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            variant = GlassVariant.TINTED,
            enabled = title.isNotBlank() && prompt.isNotBlank() && model.isNotBlank() && providerId.isNotBlank() &&
                (schedule != TaskSchedule.Interval || (minutes.toLongOrNull() ?: 0) >= 15) &&
                (schedule == TaskSchedule.Manual || delay.toLongOrNull() != null),
            onClick = {
                onSave(initial.copy(title = title.trim(), prompt = prompt.trim(), providerId = providerId, model = model, workspace = workspace,
                    schedule = schedule, intervalMinutes = minutes.toLongOrNull() ?: 60,
                    wallTime = wallTime.trim(), timeZone = timeZone.trim(), weekdays = weekdays,
                    allowImageGeneration = image && local.permission.allows(io.github.hakunm.deepseekharness.local.LocalTaskScope.imageTool),
                    firstRunAt = System.currentTimeMillis() + (delay.toLongOrNull() ?: 0) * 60_000,
                    allowWrite = write && local.permission.allows("write_file"), allowNetwork = network && local.permission.allows("http_get"),
                    permission = local.permission.name, enabled = true, revision = UUID.randomUUID().toString()))
            },
        ) { Text(text("Save automation", "保存自动化任务"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(12.dp))
    }
}
private fun formatAutomationTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

private val AUTOMATION_STRING_RES: Map<String, Int> = mapOf(
    "Result notifications enabled" to io.github.hakunm.deepseekharness.R.string.auto_ui_01_result_notifications_enabled,
    "Runs remain available in history" to io.github.hakunm.deepseekharness.R.string.auto_ui_02_runs_remain_available_in_history,
    "Task saved" to io.github.hakunm.deepseekharness.R.string.auto_ui_03_task_saved,
    "Back" to io.github.hakunm.deepseekharness.R.string.auto_ui_04_back,
    "Run history" to io.github.hakunm.deepseekharness.R.string.auto_ui_05_run_history,
    "Automations" to io.github.hakunm.deepseekharness.R.string.auto_ui_06_automations,
    "New" to io.github.hakunm.deepseekharness.R.string.auto_ui_07_new,
    "All" to io.github.hakunm.deepseekharness.R.string.auto_ui_08_all,
    "Enabled" to io.github.hakunm.deepseekharness.R.string.auto_ui_09_enabled,
    "Ended" to io.github.hakunm.deepseekharness.R.string.auto_ui_10_ended,
    "Search automations" to io.github.hakunm.deepseekharness.R.string.auto_ui_11_search_automations,
    "All run history" to io.github.hakunm.deepseekharness.R.string.auto_ui_12_all_run_history,
    "Enable result notifications" to io.github.hakunm.deepseekharness.R.string.auto_ui_13_enable_result_notifications,
    "No runs yet" to io.github.hakunm.deepseekharness.R.string.auto_ui_14_no_runs_yet,
    "Sandbox" to io.github.hakunm.deepseekharness.R.string.auto_ui_15_sandbox,
    "Unable to open this run while chat is busy" to io.github.hakunm.deepseekharness.R.string.auto_ui_16_unable_to_open_this_run_while_chat_i,
    "Open conversation" to io.github.hakunm.deepseekharness.R.string.auto_ui_17_open_conversation,
    "No automations" to io.github.hakunm.deepseekharness.R.string.auto_ui_18_no_automations,
    "Unable to open while chat is busy" to io.github.hakunm.deepseekharness.R.string.auto_ui_19_unable_to_open_while_chat_is_busy,
    "Model unbound — edit task" to io.github.hakunm.deepseekharness.R.string.auto_ui_20_model_unbound_edit_task,
    "Manual" to io.github.hakunm.deepseekharness.R.string.auto_ui_21_manual,
    "Once, no earlier than " to io.github.hakunm.deepseekharness.R.string.auto_ui_22_once_no_earlier_than,
    "Daily" to io.github.hakunm.deepseekharness.R.string.auto_ui_24_daily,
    "Weekly" to io.github.hakunm.deepseekharness.R.string.auto_ui_25_weekly,
    "Run queued; waiting for Android and network" to io.github.hakunm.deepseekharness.R.string.auto_ui_26_run_queued_waiting_for_android_and_n,
    "Running" to io.github.hakunm.deepseekharness.R.string.auto_ui_27_running,
    "Run" to io.github.hakunm.deepseekharness.R.string.auto_ui_28_run,
    "History" to io.github.hakunm.deepseekharness.R.string.auto_ui_29_history,
    "Edit" to io.github.hakunm.deepseekharness.R.string.auto_ui_30_edit,
    "Delete" to io.github.hakunm.deepseekharness.R.string.auto_ui_31_delete,
    "Delete automation?" to io.github.hakunm.deepseekharness.R.string.auto_ui_32_delete_automation,
    "Stops queued/running work. Run history and workspace files are retained." to io.github.hakunm.deepseekharness.R.string.auto_ui_33_stops_queued_running_work_run_histor,
    "Cancel" to io.github.hakunm.deepseekharness.R.string.auto_ui_34_cancel,
    "Automation" to io.github.hakunm.deepseekharness.R.string.auto_ui_35_automation,
    "Name" to io.github.hakunm.deepseekharness.R.string.auto_ui_36_name,
    "Instructions" to io.github.hakunm.deepseekharness.R.string.auto_ui_37_instructions,
    "Model: " to io.github.hakunm.deepseekharness.R.string.auto_ui_38_model,
    "Select" to io.github.hakunm.deepseekharness.R.string.auto_ui_39_select,
    "Workspace: " to io.github.hakunm.deepseekharness.R.string.auto_ui_40_workspace,
    "Schedule" to io.github.hakunm.deepseekharness.R.string.auto_ui_41_schedule,
    "Once" to io.github.hakunm.deepseekharness.R.string.auto_ui_42_once,
    "Repeat" to io.github.hakunm.deepseekharness.R.string.auto_ui_43_repeat,
    "Wall-clock time (HH:mm)" to io.github.hakunm.deepseekharness.R.string.auto_ui_44_wall_clock_time_hh_mm,
    "Timezone (e.g. Asia/Shanghai)" to io.github.hakunm.deepseekharness.R.string.auto_ui_45_timezone_e_g_asia_shanghai,
    "Stored timezone stays fixed when travelling. Missed days are skipped; DST gaps shift forward and overlaps run once at the earlier offset." to io.github.hakunm.deepseekharness.R.string.auto_ui_46_stored_timezone_stays_fixed_when_tra,
    "First run delay (minutes)" to io.github.hakunm.deepseekharness.R.string.auto_ui_47_first_run_delay_minutes,
    "Repeat interval (minimum 15 minutes)" to io.github.hakunm.deepseekharness.R.string.auto_ui_48_repeat_interval_minimum_15_minutes,
    "Android may delay scheduled runs for network, battery restrictions or Doze. Force-stopped apps cannot run until reopened." to io.github.hakunm.deepseekharness.R.string.auto_ui_49_android_may_delay_scheduled_runs_for,
    "Authorize unattended workspace writes" to io.github.hakunm.deepseekharness.R.string.auto_ui_50_authorize_unattended_workspace_write,
    "Authorize unattended HTTP GET" to io.github.hakunm.deepseekharness.R.string.auto_ui_51_authorize_unattended_http_get,
    "Authorize unattended image generation (provider imageModel required)" to io.github.hakunm.deepseekharness.R.string.auto_ui_52_authorize_unattended_image_generatio,
    "Uses current tool permission as an upper limit. No phone control or interactive approvals. Changes apply to future runs." to io.github.hakunm.deepseekharness.R.string.auto_ui_53_uses_current_tool_permission_as_an_u,
    "Save automation" to io.github.hakunm.deepseekharness.R.string.auto_ui_54_save_automation,
)

private fun resolveAutomationText(context: android.content.Context, en: String, zh: String): String {
    val resId = AUTOMATION_STRING_RES[en]
    if (resId != null) return context.getString(resId)
    return if (io.github.hakunm.deepseekharness.AppLocale.isChinese(context)) zh else en
}
