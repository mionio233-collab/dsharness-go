package io.github.hakunm.deepseekharness.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.plugins.*
import kotlinx.coroutines.*
import java.math.BigDecimal

@Composable
internal fun GoCompanionPanel(plugin: GoPlugin, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { GoCompanion.get(context) }
    val state by store.state.collectAsState()
    val error by store.error.collectAsState()
    val care = state.pets[plugin.id] ?: GoCare()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if (plugin.pet?.showDeepSeekBalance == true) 1 else 0) }
    var name by remember(care.name) { mutableStateOf(care.name.ifBlank { plugin.name }) }
    var size by remember(care.size) { mutableFloatStateOf(care.size.toFloat()) }
    var period by remember { mutableIntStateOf(0) }
    var provider by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var cached by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var usd by remember { mutableStateOf(false) }
    var exchange by remember { mutableStateOf("1") }
    var budget by remember(state.budgetCny) { mutableStateOf(state.budgetCny) }
    var low by remember(state.lowBalanceCny) { mutableStateOf(state.lowBalanceCny) }
    fun action(block: suspend () -> Unit) {
        if (busy) return
        scope.launch { busy = true; message = ""; try { block() } catch(e: CancellationException) { throw e } catch(e: Exception) { message = e.message ?: "操作失败" } finally { busy = false } }
    }
    val corePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) action {
        withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { GoLive2dFiles(context).importCore(it) } }
        message = "Cubism Core 已导入；请选择模型 ZIP"
    } }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) action {
        val key = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { GoLive2dFiles(context).importModel(it) } }
        store.care(plugin.id) { it.copy(live2d = key) }; message = "Live2D 模型已绑定此宠物"
    } }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) action {
        val data = store.export()
        withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) } }
        message = "账本和陪伴数据已导出（不含密钥及聊天正文）"
    } }
    LaunchedEffect(plugin.id) { runCatching { store.care(plugin.id) { it } }.onFailure { message = it.message.orEmpty() } }
    Dialog(onDismissRequest = { if (!busy) onBack() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row { TextButton(onClick = onBack, enabled = !busy) { Text("返回") }; Text("宠物与账本", style = MaterialTheme.typography.titleLarge) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tab == 0, { tab = 0 }, label = { Text("陪伴") })
                    FilterChip(tab == 1, { tab = 1 }, label = { Text("账本") })
                    FilterChip(tab == 2, { tab = 2 }, label = { Text("设置") })
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (tab == 0) {
                        item {
                            if (care.live2d != null) GoLive2dView(care.live2d, false, Modifier.fillMaxWidth().height(200.dp))
                            else GoPluginPreview(plugin, Modifier.fillMaxWidth().height(160.dp))
                            Text(care.name.ifBlank { plugin.name }, style = MaterialTheme.typography.titleLarge)
                            Text("${care.rank()} · 亲密度 ${care.points} · 小鱼干 ${care.treats}/20 · 完成 ${care.turns} 轮")
                            Row {
                                Button(enabled = !busy, onClick = { action { store.interact(plugin.id, false); message = "摸摸头，亲密度 +1" } }) { Text("摸头") }
                                TextButton(enabled = !busy, onClick = { action { store.interact(plugin.id, true); message = "小鱼干真香，亲密度 +5" } }) { Text("喂食") }
                                TextButton(enabled = !busy, onClick = { action { store.care(plugin.id) { it.copy(hidden = !it.hidden) } } }) { Text(if (care.hidden) "召唤" else "隐藏") }
                            }
                            val packId = plugin.pet?.packAsset
                            if (!packId.isNullOrBlank() && plugin.pet.supportsDesktopOverlay) {
                                val activeOverlay by io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.activePackId.collectAsState()
                                val overlayOn = activeOverlay == packId
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("App 外显示（悬浮到桌面）", style = MaterialTheme.typography.titleSmall)
                                        Text("切出应用时继续在桌面陪你干活", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Switch(
                                        checked = overlayOn,
                                        onCheckedChange = { on ->
                                            if (on) io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.start(context, packId)
                                            else io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.stop(context)
                                        },
                                    )
                                }
                            }
                            Text("摸头冷却 10 秒，喂食冷却 30 秒。每完成 30 轮或经过 5 小时获得 1 条小鱼干。暂停插件期间不会记录新任务。", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (tab == 1) {
                        val today = GoCompanion.day(System.currentTimeMillis())
                        val cutoff = GoCompanion.day(System.currentTimeMillis() - 6 * 86_400_000L)
                        val entries = state.entries.filter { period == 2 || GoCompanion.day(it.at) >= if (period == 0) today else cutoff }
                        val known = entries.mapNotNull { it.costCny?.toBigDecimalOrNull() }.fold(BigDecimal.ZERO, BigDecimal::add)
                        item {
                            Row { listOf("今日", "近 7 天", "全部").forEachIndexed { i, label -> TextButton(onClick = { period = i }) { Text(if (period == i) "● $label" else label) } } }
                            Text("已配置价格的费用估算：¥${known.toPlainString()}", style = MaterialTheme.typography.titleMedium)
                            Text("${entries.size} 轮 · ${entries.count { it.costCny == null }} 轮费用未知；不把未知用量记成零。")
                            if (period == 0 && state.budgetCny.toBigDecimal() > BigDecimal.ZERO && known >= state.budgetCny.toBigDecimal()) Text("今日估算已达到预算 ¥${state.budgetCny}", color = MaterialTheme.colorScheme.error)
                            Text("统计来自启用插件后的手机本机对话，最多保存 10,000 轮。价格变更只用于后续记录。", style = MaterialTheme.typography.bodySmall)
                            TextButton(enabled = !busy, onClick = { exporter.launch("dsh-go-ledger.json") }) { Text("导出完整账本") }
                            Text("余额观测", style = MaterialTheme.typography.titleMedium)
                            Text("余额下降和费用估算独立展示，不能相加。充值不会抵消观测到的下降；跨日从首次观测重新开始，仅代表部分时段。", style = MaterialTheme.typography.bodySmall)
                        }
                        items(state.balances.filter { period == 2 || it.day >= if (period == 0) today else cutoff }.reversed()) { row ->
                            OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                                Text("${row.day} · ${row.currency} · 账户 ${row.account.take(6)}")
                                Text("余额 ${row.balance} · 观测下降 ${row.decrease} · 观测增加 ${row.increase}")
                                Text("${java.text.DateFormat.getTimeInstance().format(java.util.Date(row.first))} — ${java.text.DateFormat.getTimeInstance().format(java.util.Date(row.last))}", style = MaterialTheme.typography.bodySmall)
                            } }
                        }
                        item { Text("逐轮记录", style = MaterialTheme.typography.titleMedium) }
                        items(entries.reversed(), key = { it.key }) { row ->
                            OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                                Text("${row.provider.ifBlank { "未报告服务商" }} · ${row.model.ifBlank { "未报告模型" }}")
                                Text("${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.at))} · ${row.status}", style = MaterialTheme.typography.bodySmall)
                                Text("输入 ${row.input ?: "—"} / 缓存 ${row.cached ?: "—"} / 输出 ${row.output ?: "—"}")
                                Text(if (row.costCny == null) "费用未知：未配置价格或用量不完整" else "估算 ¥${row.costCny}${if (row.incomplete) "（部分用量）" else ""}")
                                TextButton(onClick = { provider = row.provider; model = row.model; val p = state.prices[GoCompanion.priceKey(provider, model)]; input = p?.input.orEmpty(); cached = p?.cached.orEmpty(); output = p?.output.orEmpty(); usd = p?.currency == "USD"; exchange = p?.exchange ?: "1"; tab = 2 }) { Text("设置此模型价格") }
                            } }
                        }
                        if (entries.isEmpty()) item { Text("还没有逐轮记录，启用插件后完成一次本机模型对话即可开始。") }
                    }
                    if (tab == 2) {
                        item {
                            Text("宠物外观", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(name, { if (it.length <= 40) name = it }, label = { Text("宠物名字") })
                            Text("尺寸 ${size.toInt()} dp")
                            Slider(size, { size = it }, valueRange = 64f..200f)
                            Button(enabled = !busy, onClick = { action { store.care(plugin.id) { it.copy(name = name.trim(), size = size.toInt()) }; message = "已保存外观" } }) { Text("保存外观") }
                            Text("Live2D", style = MaterialTheme.typography.titleMedium)
                            Text("导入你有权使用的 Cubism Core JS 和模型 ZIP（内含一个 model3.json 及资源）。模型仅在本机离线渲染，不访问网络或 App 密钥。", style = MaterialTheme.typography.bodySmall)
                            TextButton(enabled = !busy, onClick = { corePicker.launch(arrayOf("*/*")) }) { Text("导入 Cubism Core") }
                            TextButton(enabled = !busy, onClick = { modelPicker.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) { Text("导入 Live2D 模型 ZIP") }
                            if (care.live2d != null) TextButton(enabled = !busy, onClick = { action { store.care(plugin.id) { it.copy(live2d = null) } } }) { Text("恢复原宠物形象") }
                        }
                        item {
                            Text("模型价格与预算", style = MaterialTheme.typography.titleMedium)
                            Text("填写每百万 token 单价；服务商和模型名应与账本记录一致。未填写时不估算费用。", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(provider, { provider = it.take(100) }, label = { Text("服务商") })
                            OutlinedTextField(model, { model = it.take(200) }, label = { Text("模型") })
                            OutlinedTextField(input, { input = it.take(24) }, label = { Text("非缓存输入 / 百万 token") })
                            OutlinedTextField(cached, { cached = it.take(24) }, label = { Text("缓存命中 / 百万 token") })
                            OutlinedTextField(output, { output = it.take(24) }, label = { Text("输出 / 百万 token") })
                            Row { Checkbox(usd, { usd = it }); Text("美元单价") }
                            if (usd) OutlinedTextField(exchange, { exchange = it.take(24) }, label = { Text("人民币 / 美元汇率") })
                            Button(enabled = !busy, onClick = { action { require(provider.isNotBlank() && model.isNotBlank()) { "请填写服务商与模型" }; store.price(GoCompanion.priceKey(provider, model), GoPrice(input, cached, output, if (usd) "USD" else "CNY", exchange)); message = "价格已保存，用于后续轮次" } }) { Text("保存单价") }
                            OutlinedTextField(budget, { budget = it.take(20) }, label = { Text("每日预算（人民币，0 关闭）") })
                            OutlinedTextField(low, { low = it.take(20) }, label = { Text("余额低于此金额提醒（人民币，0 关闭）") })
                            TextButton(enabled = !busy, onClick = { action { store.budget(budget, low); message = "提醒已保存" } }) { Text("保存提醒") }
                        }
                    }
                }
            }
        }
    }
}
