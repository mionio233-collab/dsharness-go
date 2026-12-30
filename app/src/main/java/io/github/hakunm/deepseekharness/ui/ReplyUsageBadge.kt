package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.local.ReplyUsage
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.text.SimpleDateFormat
import java.util.Date

/** Popup stays anchored to the badge inside its reply, never expands the transcript layout. */
@Composable
internal fun ReplyUsageBadge(usage: ReplyUsage, timestampMillis: Long?, identity: String) {
    var expanded by remember(identity) { mutableStateOf(false) }
    val color = DswTheme.colors.labelTertiary
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Surface(onClick = { expanded = !expanded }, color = androidx.compose.ui.graphics.Color.Transparent) {
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DatabaseIcon()
                    Text("${if (usage.incomplete) "已知用量" else "用量"} ${usage.total?.let(::compactTokens) ?: "—"} tok", color = color, fontSize = 11.sp, maxLines = 1)
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                Column(Modifier.width(260.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DatabaseIcon()
                        Text("用量详情", fontSize = 12.sp, color = color)
                    }
                    fun count(value: Long?) = value?.let { "$it tok" } ?: if (usage.localFreshContext) "未统计" else "—"
                    val rows = listOf(
                        (if (usage.incomplete) "已报告实际用量" else "实际总用量") to count(usage.total),
                        "服务商" to (usage.provider ?: "—"),
                        "模型" to (usage.model ?: "—"),
                        "缓存命中" to (usage.cacheHitPercent?.let { "$it%" } ?: if (usage.localFreshContext) "未统计" else "—"),
                        "未缓存输入" to count(usage.uncachedInput),
                        "缓存读取" to count(usage.cacheRead),
                        "缓存写入" to (if (usage.provider == "local" || usage.localFreshContext) "不适用" else count(usage.cacheWrite)),
                        "输出" to count(usage.output),
                    )
                    if (usage.provider == "local" || usage.localFreshContext) {
                        Text("本地 KV 缓存 ≠ 服务商计费缓存；缓存读取表示本轮实际复用的输入。", color = color, fontSize = 11.sp)
                        usage.localBackend?.let { Text(it, color = color, fontSize = 11.sp) }
                        usage.localFallbackReason?.let { Text(it, color = color, fontSize = 11.sp) }
                        usage.localCacheDisabledReason?.let { Text(it, color = color, fontSize = 11.sp) }
                        usage.loadMillis?.let { Text("模型加载：${it}ms · 输入处理：${usage.promptMillis ?: 0}ms", color = color, fontSize = 11.sp) }
                        val output = usage.output
                        fun speed(ms: Long?) = if (output != null && ms != null && ms > 0)
                            formatTokenRate(output * 1000.0 / ms)?.let { "$it tok/s" } ?: "未统计" else "未统计"
                        Text("请求平均：${speed(usage.requestMillis)}（含加载、输入处理）\n生成速度：${speed(usage.generationMillis)}（采样至生成结束）", color = color, fontSize = 11.sp)
                    }
                    if (usage.incomplete) Text("仅含已报告用量；未报告部分未知", color = color, fontSize = 11.sp)
                    rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, color = color, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(value, color = DswTheme.colors.labelSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        timestampMillis?.takeIf { it > 0 }?.let {
            Text(SimpleDateFormat("HH:mm", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).format(Date(it)), color = color,
                fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}
