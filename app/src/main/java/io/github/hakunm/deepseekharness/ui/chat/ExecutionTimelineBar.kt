package io.github.hakunm.deepseekharness.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.chat.ExecutionTimelineSnapshot
import io.github.hakunm.deepseekharness.shared.chat.TimelineEntryKind
import io.github.hakunm.deepseekharness.shared.chat.TimelinePhase
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

/**
 * Floating Liquid Glass Execution Timeline Bar positioned directly above the Composer.
 * Inspired by ccch1mneyyy/dsh-Go's live task timeline: tracks reasoning/tool steps,
 * subagent lineage, elapsed clock, pause/stop control, and mid-run steer notes.
 */
@Composable
internal fun ExecutionTimelineBar(
    snapshot: ExecutionTimelineSnapshot,
    modifier: Modifier = Modifier,
    onStop: (() -> Unit)? = null,
    onSendNote: ((String) -> Unit)? = null,
    onSelectSubagent: ((String) -> Unit)? = null,
) {
    if (!snapshot.visible) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }

    val phaseColor = when (snapshot.phase) {
        TimelinePhase.THINKING, TimelinePhase.TOOL_RUNNING -> DswTheme.colors.accent
        TimelinePhase.WAITING_APPROVAL, TimelinePhase.WAITING_QUESTION -> DswTheme.colors.warning
        TimelinePhase.COMPLETED -> DswTheme.colors.success
        TimelinePhase.PAUSED -> DswTheme.colors.labelTertiary
        TimelinePhase.IDLE -> DswTheme.colors.labelSecondary
    }
    val seconds = (snapshot.elapsedMillis / 1000L).coerceAtLeast(0L)
    val durationLabel = if (seconds < 60) "${seconds}s" else "${seconds / 60}m${seconds % 60}s"

    DswGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .animateContentSize(),
        tier = GlassTier.CHROME,
        variant = GlassVariant.CLEAR,
        cornerRadius = 20.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Collapsed header pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(phaseColor))
                Text(
                    text = snapshot.headline.ifBlank { stringResource(R.string.timeline_title) },
                    modifier = Modifier.weight(1f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = DswTheme.colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (snapshot.elapsedMillis > 0L) {
                    DswGlassBadge(text = durationLabel, contentColor = DswTheme.colors.labelSecondary)
                }
                if (snapshot.subagents.isNotEmpty()) {
                    DswGlassBadge(
                        text = stringResource(R.string.timeline_subagents, snapshot.subagents.size),
                        dotColor = DswTheme.colors.accent,
                    )
                }
                if (snapshot.queuedCount > 0) {
                    DswGlassBadge(
                        text = "队列 ${snapshot.queuedCount}",
                        dotColor = DswTheme.colors.warning,
                    )
                }
                if (onStop != null && (snapshot.phase == TimelinePhase.THINKING || snapshot.phase == TimelinePhase.TOOL_RUNNING)) {
                    IconButton(onClick = onStop, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.StopCircle, stringResource(R.string.stop_generating), Modifier.size(18.dp), tint = DswTheme.colors.danger)
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = DswTheme.colors.labelSecondary,
                )
            }

            // Expanded chronological steps + subagents + mid-run steer note
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (snapshot.entries.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 148.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            snapshot.entries.takeLast(10).forEach { entry ->
                                val icon = when (entry.kind) {
                                    TimelineEntryKind.REASONING -> Icons.Outlined.Psychology
                                    TimelineEntryKind.TOOL_CALL -> Icons.Outlined.Build
                                    TimelineEntryKind.SUBAGENT -> Icons.Outlined.AccountTree
                                    TimelineEntryKind.APPROVAL -> Icons.Outlined.WarningAmber
                                    TimelineEntryKind.NOTE, TimelineEntryKind.SYSTEM -> Icons.Outlined.CheckCircle
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        modifier = Modifier.padding(top = 2.dp).size(14.dp),
                                        tint = if (entry.active) DswTheme.colors.accent else DswTheme.colors.labelTertiary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            entry.title,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = DswTheme.colors.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (entry.detail.isNotBlank()) {
                                            Text(
                                                entry.detail,
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                color = DswTheme.colors.labelSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (snapshot.subagents.isNotEmpty() && onSelectSubagent != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "子代理协作分支",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DswTheme.colors.labelTertiary,
                            )
                            snapshot.subagents.take(4).forEach { child ->
                                DswGlassButton(
                                    onClick = { onSelectSubagent(child.sessionId) },
                                    cornerRadius = 14.dp,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Box(
                                        Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (child.running) DswTheme.colors.accent else DswTheme.colors.success),
                                    )
                                    Text(
                                        child.title.ifBlank { child.sessionId.take(12) },
                                        modifier = Modifier.weight(1f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(if (child.running) "运行中" else "查看", fontSize = 11.sp, color = DswTheme.colors.accent)
                                }
                            }
                        }
                    }

                    if (onSendNote != null && (snapshot.phase == TimelinePhase.THINKING || snapshot.phase == TimelinePhase.TOOL_RUNNING)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(DswTheme.colors.selectorFill)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (noteDraft.isEmpty()) {
                                    Text(
                                        stringResource(R.string.timeline_note_placeholder),
                                        fontSize = 12.sp,
                                        color = DswTheme.colors.labelTertiary,
                                    )
                                }
                                BasicTextField(
                                    value = noteDraft,
                                    onValueChange = { noteDraft = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(color = DswTheme.colors.labelPrimary),
                                    cursorBrush = SolidColor(DswTheme.colors.accent),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            IconButton(
                                onClick = {
                                    val cleaned = noteDraft.trim()
                                    if (cleaned.isNotEmpty()) {
                                        onSendNote(cleaned)
                                        noteDraft = ""
                                    }
                                },
                                enabled = noteDraft.isNotBlank(),
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(16.dp), tint = DswTheme.colors.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}
