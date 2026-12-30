package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.data.ConversationStats
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

/** Cylinder, including accessible semantics, shared by the reply and conversation usage. */
@Composable
internal fun DatabaseIcon() {
    val tint = DswTheme.colors.labelTertiary
    Canvas(Modifier.size(14.dp).semantics { contentDescription = "数据库用量" }) {
        val stroke = Stroke(1.2.dp.toPx())
        val left = size.width * .12f
        val width = size.width * .76f
        val height = size.height * .28f
        drawOval(tint, Offset(left, size.height * .08f), Size(width, height), style = stroke)
        drawLine(tint, Offset(left, size.height * .22f), Offset(left, size.height * .78f), stroke.width)
        drawLine(tint, Offset(left + width, size.height * .22f), Offset(left + width, size.height * .78f), stroke.width)
        for (y in listOf(.36f, .64f)) drawArc(tint, 0f, 180f, false,
            Offset(left, size.height * y), Size(width, height), style = stroke)
    }
}

internal fun formatTokenRate(rate: Double?): String? = when {
    rate == null || !rate.isFinite() || rate < 0 -> null
    rate > 0 && rate < 0.05 -> "<0.1"
    else -> String.format(java.util.Locale.ROOT, "%.1f", rate)
}

/** Rounds = user turns; steps = completed tool results. Missing measurements stay unknown. */
@Composable
internal fun ConversationStatsRow(stats: ConversationStats?) {
    val color = DswTheme.colors.labelTertiary
    Row(Modifier.fillMaxWidth().navigationBarsPadding()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        fun value(number: Int?) = number?.toString() ?: "—"
        Text("${value(stats?.rounds)} 轮 · ${value(stats?.steps)} 步", color = color, fontSize = 11.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(Icons.Outlined.Speed, "请求平均速度（含思考及等待时间）", Modifier.size(14.dp), tint = color)
            Text("${if (stats?.speedEstimated == true) "思考+输出估算 " else "平均 "}${formatTokenRate(stats?.tokensPerSecond) ?: "—"} tok/s", color = color, fontSize = 11.sp, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            DatabaseIcon()
            val liveTotal = stats?.liveTotalTokens
            if (liveTotal != null) {
                Text("${if (stats.tokensEstimated) "本轮估算 " else "本轮 "}${compactTokens(liveTotal)} tok", color = color, fontSize = 11.sp, maxLines = 1)
            }
            Text("${if (liveTotal != null || stats?.usageIncomplete == true) "已知 " else ""}${stats?.totalTokens?.let(::compactTokens) ?: "—"} tok", color = color, fontSize = 11.sp, maxLines = 1)
        }
        listOfNotNull(stats?.provider, stats?.model?.let { if (it.length > 18) it.take(16) + "…" else it }).takeIf { it.isNotEmpty() }?.let {
            Text(it.joinToString(" · "), color = color, fontSize = 11.sp, maxLines = 1)
        }
        Text("缓存 ${stats?.cacheHitPercent?.let { "$it%" } ?: "—"}", color = color, fontSize = 11.sp, maxLines = 1)
        val percent = stats?.contextPercent
        Canvas(Modifier.size(14.dp).semantics { contentDescription = "上下文占用 ${percent?.let { "$it%" } ?: "未知"}" }) {
            drawCircle(color.copy(alpha = .25f), style = Stroke(1.5.dp.toPx()))
            if (percent != null) drawArc(color, -90f, percent * 3.6f, false, style = Stroke(1.5.dp.toPx()))
        }
        Text("上下文 ${if (stats?.contextEstimated == true) "估算 " else ""}${percent?.let { "$it%" } ?: "—"}" +
            (stats?.contextLimit?.let { " (${stats.contextTokens?.let(::compactTokens) ?: "—"}/${compactTokens(it)})" } ?: " · 上限未知"),
            color = color, fontSize = 11.sp, maxLines = 1)
    }
}
